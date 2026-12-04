package com.gtmc.tabsync;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.slf4j.Logger;

/**
 * GtmcTab 配置：从插件数据目录的 config.yml 读取，文件不存在时生成默认值。
 *
 * <p>只依赖 JDK（自带的 {@link TinyYaml} 解析器），不碰 Velocity 内置的 snakeyaml/configurate，
 * 避免插件类加载器隔离带来的 NoClassDefFoundError。</p>
 */
public final class TabConfig {

    /** 一个子服在 TAB 里的标签（文字 + 颜色）。 */
    public record Label(String text, TextColor color) {
    }

    public final boolean enabled;
    public final int refreshIntervalMs;
    public final int postLoginDelayMs;
    public final int postConnectDelayMs;
    public final int disconnectDelayMs;
    public final Map<String, Label> serverLabels;
    public final TextColor nameColor;
    public final boolean broadcastEnabled;
    public final String broadcastChannel;
    public final int broadcastIntervalMs;
    public final boolean broadcastIncludeMax;

    private TabConfig(boolean enabled, int refreshIntervalMs, int postLoginDelayMs, int postConnectDelayMs,
                      int disconnectDelayMs, Map<String, Label> serverLabels, TextColor nameColor,
                      boolean broadcastEnabled, String broadcastChannel, int broadcastIntervalMs,
                      boolean broadcastIncludeMax) {
        this.enabled = enabled;
        this.refreshIntervalMs = refreshIntervalMs;
        this.postLoginDelayMs = postLoginDelayMs;
        this.postConnectDelayMs = postConnectDelayMs;
        this.disconnectDelayMs = disconnectDelayMs;
        this.serverLabels = serverLabels;
        this.nameColor = nameColor;
        this.broadcastEnabled = broadcastEnabled;
        this.broadcastChannel = broadcastChannel;
        this.broadcastIntervalMs = broadcastIntervalMs;
        this.broadcastIncludeMax = broadcastIncludeMax;
    }

    /** 内置默认值：与默认 config.yml 一致，配置读不出来时用它，保证插件照常工作。 */
    public static TabConfig defaults() {
        Map<String, Label> labels = new LinkedHashMap<>();
        labels.put("minigame", new Label("小游戏", NamedTextColor.GREEN));
        labels.put("pvp", new Label("1.8PVP", NamedTextColor.RED));
        labels.put("1.8pvp", new Label("1.8PVP", NamedTextColor.RED));
        labels.put("testgame", new Label("测试", NamedTextColor.YELLOW));
        labels.put("default", new Label("{server}", NamedTextColor.GRAY));
        return new TabConfig(true, 2000, 500, 800, 1000, labels, NamedTextColor.WHITE,
                true, "gtmctab:online", 1000, true);
    }

    /** 某个子服的标签；没配就用 default（default 里可用 {server} 占位符）。 */
    public Label labelFor(String server) {
        Label label = serverLabels.get(server == null ? "" : server.toLowerCase(Locale.ROOT));
        if (label != null) {
            return label;
        }
        Label fallback = serverLabels.get("default");
        return fallback != null ? fallback : new Label("{server}", NamedTextColor.GRAY);
    }

    /** 读配置；文件缺失会写一份默认的，语法错误则退回默认值并记一条警告。 */
    public static TabConfig load(Path directory, Logger logger) {
        Path file = directory.resolve("config.yml");
        try {
            if (!Files.isDirectory(directory)) {
                Files.createDirectories(directory);
            }
            if (!Files.exists(file)) {
                Files.writeString(file, DEFAULT_FILE, StandardCharsets.UTF_8);
                logger.info("已生成默认配置文件 {}", file);
            }
        } catch (IOException e) {
            logger.warn("无法创建默认配置文件 {}：{}", file, e.toString());
            return defaults();
        }
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("读取配置文件 {} 失败，使用默认配置：{}", file, e.toString());
            return defaults();
        }
        try {
            return parse(TinyYaml.parse(text));
        } catch (RuntimeException e) {
            logger.warn("配置文件 {} 解析失败，使用默认配置：{}", file, e.toString());
            return defaults();
        }
    }

    private static TabConfig parse(Map<String, Object> root) {
        Map<String, Object> broadcast = map(root, "online-broadcast");
        Map<String, Object> labelsRoot = map(root, "server-labels");

        Map<String, Label> labels = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : labelsRoot.entrySet()) {
            Map<String, Object> one = asMap(entry.getValue());
            if (one == null) {
                continue;
            }
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            String text = str(one, "text", "{server}");
            String color = str(one, "color", "gray");
            labels.put(key, new Label(text, color(color, NamedTextColor.GRAY)));
        }
        if (labels.isEmpty()) {
            labels = defaults().serverLabels;
        }

        return new TabConfig(
                bool(root, "enabled", true),
                Math.max(500, integer(root, "refresh-interval-ms", 2000)),
                Math.max(0, integer(root, "post-login-delay-ms", 500)),
                Math.max(0, integer(root, "post-connect-delay-ms", 800)),
                Math.max(0, integer(root, "disconnect-delay-ms", 1000)),
                labels,
                color(str(root, "name-color", "white"), NamedTextColor.WHITE),
                bool(broadcast, "enabled", true),
                str(broadcast, "channel", "gtmctab:online"),
                Math.max(200, integer(broadcast, "interval-ms", 1000)),
                bool(broadcast, "include-max", true));
    }

    private static TextColor color(String raw, TextColor fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String value = raw.trim();
        if (value.startsWith("#")) {
            TextColor hex = TextColor.fromHexString(value);
            return hex != null ? hex : fallback;
        }
        NamedTextColor named = NamedTextColor.NAMES.value(value.toLowerCase(Locale.ROOT));
        return named != null ? named : fallback;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> raw ? (Map<String, Object>) raw : null;
    }

    private static Map<String, Object> map(Map<String, Object> root, String key) {
        Map<String, Object> value = asMap(root.get(key));
        return value != null ? value : Map.of();
    }

    private static String str(Map<String, Object> root, String key, String fallback) {
        Object value = root.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    private static boolean bool(Map<String, Object> root, String key, boolean fallback) {
        Object value = root.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> fallback;
        };
    }

    private static int integer(Map<String, Object> root, String key, int fallback) {
        Object value = root.get(key);
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 默认配置文件内容（首次启动写进 plugins/gtmctab/config.yml）。 */
    private static final String DEFAULT_FILE = """
            # ============================================================
            # GtmcTab 配置文件
            # 修改后执行 /gtmctab reload 立即生效，不需要重启 Velocity。
            # ============================================================

            # 是否启用「跨服 TAB 列表同步」：让每个玩家在自己服的 TAB 列表里
            # 额外看到其它子服的在线玩家（本服玩家仍由后端自己维护）。
            enabled: true

            # 跨服名单对账间隔（毫秒）。越小越及时，越大越省性能。
            refresh-interval-ms: 2000

            # 登录 / 切服 / 退出后，延迟多少毫秒再对账一次（等后端把本服名单下发完）
            post-login-delay-ms: 500
            post-connect-delay-ms: 800
            disconnect-delay-ms: 1000

            # 跨服玩家在 TAB 里显示的玩家名颜色（支持英文颜色名或 #RRGGBB）
            name-color: "white"

            # 每个子服的标签：TAB 里显示成 [标签] 玩家名
            # 支持颜色名（green/red/yellow/aqua/...）或 #RRGGBB；没列出的子服走 default
            # default 的 text 里可以用 {server} 占位符显示子服原名
            server-labels:
              minigame:
                text: "小游戏"
                color: "green"
              pvp:
                text: "1.8PVP"
                color: "red"
              1.8pvp:
                text: "1.8PVP"
                color: "red"
              testgame:
                text: "测试"
                color: "yellow"
              default:
                text: "{server}"
                color: "gray"

            # 向所有子服广播「整个 Velocity 的在线人数」，供后端插件（如 HubCore）
            # 在自己的 TAB 头部/底部显示全服人数。
            # 协议：插件通道 gtmctab:online，大端 4 字节在线人数（include-max=true 时再跟 4 字节上限）
            online-broadcast:
              enabled: true
              # 插件通道名（不要和别的插件冲突；改这里要同步改 HubCore 的 tab.network-channel）
              channel: "gtmctab:online"
              # 广播间隔（毫秒）
              interval-ms: 1000
              # 是否附带上限人数（velocity.toml 的 show-max-players，当前 67）
              include-max: true
            """;

    /**
     * 极简 YAML 子集解析器：只认 `key: value`、按缩进的嵌套、引号字符串、布尔、整数和 # 注释。
     * 够本插件的配置用，不引入任何第三方库。
     */
    static final class TinyYaml {

        private TinyYaml() {
        }

        static Map<String, Object> parse(String text) {
            Map<String, Object> root = new LinkedHashMap<>();
            List<Map<String, Object>> stackMaps = new ArrayList<>();
            List<Integer> stackIndents = new ArrayList<>();
            stackMaps.add(root);
            stackIndents.add(-1);

            for (String rawLine : text.split("\n", -1)) {
                String line = stripComment(rawLine);
                if (line.isBlank()) {
                    continue;
                }
                int indent = 0;
                while (indent < line.length() && line.charAt(indent) == ' ') {
                    indent++;
                }
                String body = line.substring(indent).stripTrailing();
                int colon = findColon(body);
                if (colon <= 0) {
                    continue;
                }
                String key = unquote(body.substring(0, colon).trim());
                String value = body.substring(colon + 1).trim();
                while (stackIndents.get(stackIndents.size() - 1) >= indent) {
                    stackIndents.remove(stackIndents.size() - 1);
                    stackMaps.remove(stackMaps.size() - 1);
                }
                Map<String, Object> parent = stackMaps.get(stackMaps.size() - 1);
                if (value.isEmpty()) {
                    Map<String, Object> child = new LinkedHashMap<>();
                    parent.put(key, child);
                    stackMaps.add(child);
                    stackIndents.add(indent);
                } else {
                    parent.put(key, scalar(value));
                }
            }
            return root;
        }

        private static String stripComment(String line) {
            boolean single = false;
            boolean doubleQuote = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '\'' && !doubleQuote) {
                    single = !single;
                } else if (c == '"' && !single) {
                    doubleQuote = !doubleQuote;
                } else if (c == '#' && !single && !doubleQuote && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                    return line.substring(0, i);
                }
            }
            return line;
        }

        private static int findColon(String body) {
            boolean single = false;
            boolean doubleQuote = false;
            for (int i = 0; i < body.length(); i++) {
                char c = body.charAt(i);
                if (c == '\'' && !doubleQuote) {
                    single = !single;
                } else if (c == '"' && !single) {
                    doubleQuote = !doubleQuote;
                } else if (c == ':' && !single && !doubleQuote) {
                    if (i + 1 >= body.length() || Character.isWhitespace(body.charAt(i + 1))) {
                        return i;
                    }
                }
            }
            return -1;
        }

        private static String unquote(String text) {
            if (text.length() >= 2) {
                char first = text.charAt(0);
                char last = text.charAt(text.length() - 1);
                if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                    return text.substring(1, text.length() - 1);
                }
            }
            return text;
        }

        private static Object scalar(String value) {
            String text = unquote(value).trim();
            if (text.equalsIgnoreCase("true")) {
                return Boolean.TRUE;
            }
            if (text.equalsIgnoreCase("false")) {
                return Boolean.FALSE;
            }
            if (text.matches("-?\\d+")) {
                try {
                    return Integer.valueOf(text);
                } catch (NumberFormatException ignored) {
                    try {
                        return Long.valueOf(text);
                    } catch (NumberFormatException ignoredToo) {
                        return text;
                    }
                }
            }
            return text;
        }
    }
}
