package com.npcmenu.npc;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 执行配置里写的“动作”行，支持前缀：
 * <pre>
 *   [player] / player:     以玩家身份执行指令
 *   [console] / console:   以控制台身份执行指令
 *   [connect] / connect:   让 Velocity/BungeeCord 把玩家送到指定子服
 *   [message] / message:   只给玩家发一条消息
 *   [broadcast]            全服广播
 *   [sound]                播放音效
 *   [close]                关闭当前界面
 *   [open] 菜单id          打开另一个菜单
 *   不带前缀的按 settings.default-command-type 执行（默认 player）
 * </pre>
 *
 * 另：以 /server &lt;子服&gt; 开头的行会自动转成代理转服（Velocity 的 /server 是代理指令，
 * 后端 Spigot 并不认识，直接 performCommand 只会得到“未知指令”）。
 */
public final class ActionRunner {

    /** 1.8 服务端只认不带命名空间的旧频道名；Velocity 会把它映射到 bungeecord:main。 */
    public static final String PROXY_CHANNEL = "BungeeCord";

    private ActionRunner() {
    }

    public static void run(NpcMenuPlugin plugin, Player player, List<String> lines, Map<String, String> placeholders) {
        if (player == null || lines == null || lines.isEmpty()) {
            return;
        }
        for (String line : lines) {
            if (line == null || line.trim().isEmpty()) {
                continue;
            }
            String command = apply(line, placeholders).trim();
            if (command.isEmpty()) {
                continue;
            }
            try {
                execute(plugin, player, command);
            } catch (Exception e) {
                plugin.getLogger().warning("执行动作失败 [" + command + "]: " + e);
            }
        }
    }

    private static void execute(NpcMenuPlugin plugin, Player player, String command) {
        String lower = command.toLowerCase(Locale.ROOT);
        if (startsWith(lower, "player:", "[player]") || startsWith(lower, "p:")) {
            perform(plugin, player, strip(command));
        } else if (startsWith(lower, "console:", "[console]") || startsWith(lower, "server:")) {
            dispatchConsole(plugin, strip(command));
        } else if (startsWith(lower, "connect:", "[connect]")) {
            connect(plugin, player, strip(command));
        } else if (lower.startsWith("/server ")) {
            // 玩家常直接写 /server lobby：后端没有这个指令，这里转成代理转服
            connect(plugin, player, command.substring("/server".length()).trim());
        } else if (startsWith(lower, "message:", "[message]") || startsWith(lower, "msg:")) {
            player.sendMessage(Text.color(strip(command)));
        } else if (startsWith(lower, "broadcast:", "[broadcast]")) {
            Bukkit.broadcastMessage(Text.color(strip(command)));
        } else if (startsWith(lower, "sound:", "[sound]")) {
            playSound(player, strip(command));
        } else if (lower.equals("close") || lower.equals("[close]") || lower.equals("close:")) {
            player.closeInventory();
        } else if (startsWith(lower, "open:", "[open]")) {
            plugin.getMenuService().open(player, strip(command), null);
        } else {
            String type = plugin.getConfig().getString("settings.default-command-type", "player");
            if (type.equalsIgnoreCase("console")) {
                dispatchConsole(plugin, strip(command));
            } else {
                perform(plugin, player, strip(command));
            }
        }
    }

    private static void perform(NpcMenuPlugin plugin, Player player, String command) {
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            return;
        }
        if (!player.performCommand(command)) {
            plugin.getLogger().warning("玩家 " + player.getName() + " 无法执行指令 /" + command
                    + "（该指令不存在，或不是本子服的指令；Velocity 转服请用 connect: 前缀）");
        }
    }

    private static void dispatchConsole(NpcMenuPlugin plugin, String command) {
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            return;
        }
        if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)) {
            plugin.getLogger().warning("控制台无法执行指令 /" + command + "（该指令不存在）");
        }
    }

    /**
     * 通过 BungeeCord 插件消息通道请求代理把玩家送到指定子服。
     * Velocity 默认开启 bungee-plugin-message-channel；子服名要与 velocity.toml [servers] 里的一致。
     */
    public static void connect(NpcMenuPlugin plugin, Player player, String server) {
        if (player == null || server == null) {
            return;
        }
        server = server.trim();
        if (server.isEmpty()) {
            return;
        }
        if (!player.isOnline()) {
            return;
        }
        byte[] payload = connectPayload(server);
        if (payload == null) {
            return;
        }
        player.sendPluginMessage(plugin, PROXY_CHANNEL, payload);
        if (plugin != null) {
            plugin.debug("请求转服: " + player.getName() + " -> " + server);
        }
    }

    /** 打包 BungeeCord 通道的 Connect 负载：UTF("Connect") + UTF(子服名)。 */
    public static byte[] connectPayload(String server) {
        if (server == null || server.trim().isEmpty()) {
            return null;
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF("Connect");
            out.writeUTF(server.trim());
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /** 播放音效，名字写错就静默忽略。 */
    public static void playSound(Player player, String name) {
        if (player == null || name == null || name.isEmpty()) {
            return;
        }
        try {
            Sound sound = Sound.valueOf(name.toUpperCase(Locale.ROOT).replace('.', '_'));
            player.playSound(player.getLocation(), sound, 1.0F, 1.0F);
        } catch (Exception ignored) {
            // 无效音效
        }
    }

    private static boolean startsWith(String value, String... prefixes) {
        for (String prefix : prefixes) {
            if (value.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String strip(String command) {
        int idx = command.indexOf(':');
        if (idx > 0 && !command.startsWith("/")) {
            String head = command.substring(0, idx).toLowerCase(Locale.ROOT);
            if (head.startsWith("[") || isPrefixWord(head)) {
                return command.substring(idx + 1).trim();
            }
        }
        if (command.startsWith("[")) {
            int close = command.indexOf(']');
            if (close > 0) {
                return command.substring(close + 1).trim();
            }
        }
        return command.trim();
    }

    private static boolean isPrefixWord(String head) {
        return head.equals("player") || head.equals("console") || head.equals("server") || head.equals("message")
                || head.equals("msg") || head.equals("broadcast") || head.equals("sound") || head.equals("open")
                || head.equals("connect") || head.equals("p");
    }

    private static String apply(String line, Map<String, String> placeholders) {
        if (placeholders == null || placeholders.isEmpty()) {
            return line;
        }
        String out = line;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            if (entry.getKey() != null) {
                out = out.replace("{" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
            }
        }
        return out;
    }
}
