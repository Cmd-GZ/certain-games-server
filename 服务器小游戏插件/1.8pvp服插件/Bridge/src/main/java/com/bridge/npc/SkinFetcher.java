package com.bridge.npc;

import com.bridge.BridgePlugin;
import com.bridge.util.Yaml;
import com.mojang.authlib.properties.Property;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code https://api.mojang.com/users/profiles/minecraft/<name>} -&gt; 皮肤属性
 */
public class SkinFetcher {

    private static final Pattern VALUE = Pattern.compile("\"value\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern SIGNATURE = Pattern.compile("\"signature\"\\s*:\\s*\"([^\"]+)\"");

    /** 失败多久后重试。 */
    private static final long RETRY_MS = 5L * 60L * 1000L;

    private final BridgePlugin plugin;
    private final File file;
    private final Map<String, String[]> cache = new HashMap<>();
    private final Set<String> fetching = new HashSet<>();
    private final Map<String, Long> failed = new HashMap<>();

    public SkinFetcher(BridgePlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "skins.yml");
    }

    public void load() {
        cache.clear();
        failed.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration config = Yaml.load(file);
        ConfigurationSection root = config.getConfigurationSection("skins");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            String value = root.getString(key + ".value");
            String signature = root.getString(key + ".signature");
            if (value != null && !value.isEmpty()) {
                cache.put(key.toLowerCase(), new String[]{value, signature});
            }
        }
        plugin.debug("已加载 " + cache.size() + " 个皮肤缓存。");
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        config.createSection("skins");
        for (Map.Entry<String, String[]> entry : cache.entrySet()) {
            String[] skin = entry.getValue();
            config.set("skins." + entry.getKey() + ".value", skin[0]);
            if (skin.length > 1 && skin[1] != null) {
                config.set("skins." + entry.getKey() + ".signature", skin[1]);
            }
        }
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        Yaml.save(config, file);
    }

    /** 取皮肤属性，未缓存且无法同步获取时返回 null（先返回 null，稍后自动刷新）。 */
    public Property getSkin(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String key = name.toLowerCase();
        String[] skin = cache.get(key);
        if (skin != null) {
            return new Property("textures", skin[0], skin.length > 1 ? skin[1] : null);
        }
        Long failTime = failed.get(key);
        if (failTime != null && System.currentTimeMillis() - failTime < RETRY_MS) {
            return null;
        }
        fetch(name);
        return null;
    }

    private void fetch(final String name) {
        final String key = name.toLowerCase();
        synchronized (fetching) {
            if (!fetching.add(key)) {
                return;
            }
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override
            public void run() {
                String[] skin = null;
                try {
                    skin = download(name);
                } catch (Exception ex) {
                    plugin.getLogger().warning("获取皮肤 " + name + " 失败: " + ex.getMessage());
                }
                synchronized (fetching) {
                    fetching.remove(key);
                }
                if (skin == null) {
                    failed.put(key, System.currentTimeMillis());
                    return;
                }
                failed.remove(key);
                cache.put(key, skin);
                save();
                Bukkit.getScheduler().runTask(plugin, new Runnable() {
                    @Override
                    public void run() {
                        plugin.npcs().renderer().refreshAll();
                    }
                });
            }
        });
    }

    private String[] download(String name) {
        String uuid = fetchUuid(name);
        if (uuid == null) {
            return null;
        }
        String text = http("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false");
        if (text == null) {
            return null;
        }
        Matcher value = VALUE.matcher(text);
        if (!value.find()) {
            return null;
        }
        Matcher signature = SIGNATURE.matcher(text);
        return new String[]{value.group(1), signature.find() ? signature.group(1) : null};
    }

    private String fetchUuid(String name) {
        String text = http("https://api.mojang.com/users/profiles/minecraft/" + name);
        if (text == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\"").matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1);
    }

    private String http(String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("User-Agent", "Bridge/1.0");
            if (connection.getResponseCode() != 200) {
                return null;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
            reader.close();
            return builder.toString();
        } catch (Exception ex) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
