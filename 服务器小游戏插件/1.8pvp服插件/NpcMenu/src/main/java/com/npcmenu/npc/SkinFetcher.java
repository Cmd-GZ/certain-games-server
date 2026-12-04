package com.npcmenu.npc;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.NpcData;
import com.npcmenu.data.Storage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 皮肤来源：优先本地缓存，缓存没有就异步查 Mojang，拿不到返回 null。
 *
 * <p>new URL(String) 在 JDK20+ 被标记为过时（推荐 URI.toURL()），但本插件运行在
 * Java 8 服务端上，那里的正确写法就是 new URL(String)，这里显式忽略该提示。</p>
 */
@SuppressWarnings("deprecation")
public class SkinFetcher {

    private static final Pattern NAME_PATTERN = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\"");
    private static final Pattern VALUE_PATTERN = Pattern.compile("\"value\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern SIGNATURE_PATTERN = Pattern.compile("\"signature\"\\s*:\\s*\"([^\"]+)\"");

    private final NpcMenuPlugin plugin;
    private final Map<String, Skin> memory = new ConcurrentHashMap<String, Skin>();
    private final Map<String, Boolean> fetching = new ConcurrentHashMap<String, Boolean>();

    public SkinFetcher(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    public int size() {
        return memory.size();
    }

    public void clear() {
        memory.clear();
    }

    public Skin cached(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        String key = name.trim().toLowerCase(Locale.ROOT);
        Skin skin = memory.get(key);
        if (skin != null && skin.isComplete()) {
            return skin;
        }
        Storage.CachedSkin stored = plugin.getSkins().cache().get(key);
        if (stored == null) {
            return null;
        }
        int days = plugin.getConfig().getInt("settings.skin-cache-days", 30);
        if (days > 0 && System.currentTimeMillis() - stored.time > days * 86400000L) {
            plugin.getSkins().cache().remove(key);
            return null;
        }
        Skin converted = Skin.from(stored);
        if (converted != null && converted.isComplete()) {
            memory.put(key, converted);
            return converted;
        }
        return null;
    }

    public void cache(Skin skin) {
        if (skin == null || !skin.isComplete()) {
            return;
        }
        String key = skin.name.toLowerCase(Locale.ROOT);
        memory.put(key, skin);
        plugin.getSkins().cache().put(key, skin.toCached(System.currentTimeMillis()));
        plugin.getSkins().save();
    }

    /**
     * 异步读取皮肤，回调一定在主线程执行（可能拿到 null）。
     *
     * @param force 为 true 时忽略缓存强制刷新
     */
    public void fetch(final String name, final boolean force, final Consumer<Skin> callback) {
        if (name == null || name.trim().isEmpty()) {
            deliver(callback, null);
            return;
        }
        final String key = name.trim();
        if (!force) {
            Skin cached = cached(key);
            if (cached != null) {
                deliver(callback, cached);
                return;
            }
        }
        if (fetching.putIfAbsent(key.toLowerCase(Locale.ROOT), Boolean.TRUE) != null) {
            Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
                @Override
                public void run() {
                    deliver(callback, cached(key));
                }
            }, 40L);
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override
            public void run() {
                Skin result = null;
                try {
                    result = download(key);
                } catch (Exception e) {
                    plugin.debug("皮肤拉取失败 " + key + ": " + e);
                } finally {
                    fetching.remove(key.toLowerCase(Locale.ROOT));
                }
                final Skin skin = result;
                if (skin != null && skin.isComplete()) {
                    cacheInMemory(skin);
                }
                Bukkit.getScheduler().runTask(plugin, new Runnable() {
                    @Override
                    public void run() {
                        if (skin != null && skin.isComplete()) {
                            // 新皮肤到手，让在线玩家重新看到 NPC
                            plugin.getNpcManager().refreshAll();
                        }
                        deliver(callback, skin);
                    }
                });
            }
        });
    }

    private void cacheInMemory(Skin skin) {
        String key = skin.name.toLowerCase(Locale.ROOT);
        memory.put(key, skin);
        plugin.getSkins().cache().put(key, skin.toCached(System.currentTimeMillis()));
        plugin.getSkins().save();
    }

    private void deliver(Consumer<Skin> callback, Skin skin) {
        if (callback == null) {
            return;
        }
        try {
            callback.accept(skin);
        } catch (Exception e) {
            plugin.getLogger().warning("皮肤回调出错: " + e);
        }
    }

    /**
     * 同步查询 Mojang（只能在异步线程调用）。
     */
    public Skin download(String name) throws Exception {
        String lookup = url("https://api.mojang.com/users/profiles/minecraft/"
                + URLEncoder.encode(name, "UTF-8"));
        String profileJson = read(lookup);
        if (profileJson == null || profileJson.isEmpty()) {
            return null;
        }
        Matcher idMatcher = ID_PATTERN.matcher(profileJson);
        if (!idMatcher.find()) {
            return null;
        }
        String uuid = idMatcher.group(1);
        String realName = name;
        Matcher nameMatcher = NAME_PATTERN.matcher(profileJson);
        if (nameMatcher.find()) {
            realName = nameMatcher.group(1);
        }
        String session = read(url("https://sessionserver.mojang.com/session/minecraft/profile/"
                + uuid + "?unsigned=false"));
        if (session == null || session.isEmpty()) {
            return null;
        }
        Matcher valueMatcher = VALUE_PATTERN.matcher(session);
        if (!valueMatcher.find()) {
            return null;
        }
        String value = jsonUnescape(valueMatcher.group(1));
        String signature = "";
        Matcher signatureMatcher = SIGNATURE_PATTERN.matcher(session);
        if (signatureMatcher.find()) {
            signature = jsonUnescape(signatureMatcher.group(1));
        }
        if (value.isEmpty()) {
            return null;
        }
        return new Skin(realName, value, signature);
    }

    /**
     * 刷新所有在线玩家身上的 NPC（切世界、重登、换皮肤后调用）。
     */
    public void refreshNearby(UUID except) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (except != null && player.getUniqueId().equals(except)) {
                continue;
            }
            plugin.getNpcRenderer().refresh(player);
        }
    }

    /**
     * 给某个 NPC 换皮肤后，刷新所有看着它的玩家。
     */
    public void refreshNpc(NpcData npc) {
        plugin.getNpcRenderer().refresh(npc);
    }

    private String url(String raw) throws Exception {
        return raw;
    }

    private String read(String address) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(plugin.getConfig().getInt("settings.skin-timeout-ms", 8000));
            connection.setReadTimeout(plugin.getConfig().getInt("settings.skin-timeout-ms", 8000));
            connection.setRequestProperty("User-Agent", "NpcMenu/1.0 (PaperSpigot 1.8.8)");
            connection.setRequestProperty("Accept", "application/json");
            int code = connection.getResponseCode();
            if (code != 200) {
                return null;
            }
            InputStream stream = connection.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
            reader.close();
            return builder.toString();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * 简易 JSON 字符串反转义（Mojang 会把 = 写成 \u003d，把 / 写成 \/）。
     */
    private static String jsonUnescape(String input) {
        if (input.indexOf('\\') < 0) {
            return input;
        }
        StringBuilder builder = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\\' && i + 1 < input.length()) {
                char next = input.charAt(++i);
                switch (next) {
                    case 'u':
                        if (i + 4 < input.length()) {
                            try {
                                builder.append((char) Integer.parseInt(input.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                builder.append(next);
                            }
                        } else {
                            builder.append(next);
                        }
                        break;
                    case 'n':
                        builder.append('\n');
                        break;
                    case 't':
                        builder.append('\t');
                        break;
                    case 'r':
                        builder.append('\r');
                        break;
                    default:
                        builder.append(next);
                        break;
                }
            } else {
                builder.append(c);
            }
        }
        return builder.toString();
    }
}
