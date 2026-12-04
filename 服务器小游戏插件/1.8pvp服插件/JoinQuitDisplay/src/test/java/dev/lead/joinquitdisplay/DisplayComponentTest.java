package dev.lead.joinquitdisplay;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.UUID;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Dependency-free smoke test for the classes that do not need a running server.
 *
 * <p>Run with: {@code java -cp <spigot-api>:<snakeyaml>:<classes> dev.lead.joinquitdisplay.DisplayComponentTest}
 */
public final class DisplayComponentTest {

    private static int checks;

    private DisplayComponentTest() {
    }

    public static void main(String[] args) {
        testDecode();
        testRenderer();
        testConfig();
        testShippedConfig();
        System.out.println("DisplayComponentTest OK (" + checks + " checks)");
    }

    private static void testDecode() {
        UUID playerId = UUID.fromString("12345678-1234-5678-1234-567812345678");

        DisplayEvent join = DisplayEvent.decode(event(1, 1, playerId, "Steve", 12));
        check(join != null, "valid join event decodes");
        equal(DisplayEvent.Type.JOIN, join.type(), "join type");
        equal(playerId, join.playerId(), "join uuid");
        equal("Steve", join.playerName(), "join name");
        equal(12, join.online(), "join online");

        DisplayEvent quit = DisplayEvent.decode(event(1, 2, playerId, "玩家", -5));
        check(quit != null, "valid quit event decodes");
        equal(DisplayEvent.Type.QUIT, quit.type(), "quit type");
        equal("玩家", quit.playerName(), "UTF name");
        equal(0, quit.online(), "negative online is clamped");

        check(DisplayEvent.decode(null) == null, "null payload rejected");
        check(DisplayEvent.decode(new byte[0]) == null, "empty payload rejected");
        check(DisplayEvent.decode(event(2, 1, playerId, "Steve", 1)) == null,
                "unsupported version rejected");
        DisplayEvent switchEvent = DisplayEvent.decode(event(1, 3, playerId, "Steve", 7));
        check(switchEvent != null, "switch event decodes");
        equal(DisplayEvent.Type.SWITCH, switchEvent.type(), "switch type");
        equal(7, switchEvent.online(), "switch online");
        check(DisplayEvent.decode(event(1, 4, playerId, "Steve", 1)) == null,
                "unknown type rejected");
        check(DisplayEvent.decode(event(1, 1, playerId, "", 1)) == null,
                "empty name rejected");
        check(DisplayEvent.decode(event(1, 1, playerId, repeat('a', 65), 1)) == null,
                "long name rejected");
    }

    private static void testRenderer() {
        MessageRenderer renderer = new MessageRenderer();

        String rendered = renderer.render(
                "&a[+] %title%%player% &7在线: &f%online%/%server_online% &8%world% %server%",
                "Steve",
                "Steve",
                "&6[VIP] ",
                12,
                3,
                "world",
                "Lobby");
        equal(ChatColor.GREEN + "[+] "
                + ChatColor.GOLD + "[VIP] "
                + "Steve "
                + ChatColor.GRAY + "在线: "
                + ChatColor.WHITE + "12/3 "
                + ChatColor.DARK_GRAY + "world Lobby", rendered, "full render");

        equal(ChatColor.GREEN.toString() + ChatColor.GOLD + "[VIP] Alex",
                renderer.render("&a%player%", "Alex", "Alex", "&6[VIP] ", 1, 1, "world", "S"),
                "title is inserted before player when %title% is absent");

        equal(ChatColor.GOLD + "Prefix "
                        + ChatColor.GREEN + "Steve",
                renderer.render("&6Prefix &a%player%", "Steve", "Steve", "", 1, 1, "world", "S"),
                "no implicit title when title is empty");

        equal("&cBadName", renderer.render("%player%", "&cBadName", "&cBadName", "", 1, 1, "w", "s"),
                "player name is not color-translated");

        equal(ChatColor.AQUA + "Nick",
                renderer.render("%displayname%", "Steve", "&bNick", "", 1, 1, "w", "s"),
                "display name keeps its configured colors");

        equal(ChatColor.GOLD + "[Steve] ",
                renderer.renderTitle("&6[%player%] ", "Steve", "Steve", "world", "S"),
                "title render");

        equal("100%", renderer.render("%online%%", "S", "S", "", 100, 100, "w", "s"),
                "percent signs in values are not re-rendered");

        check(renderer.render(null, null, null, null, -1, -1, null, null).isEmpty(),
                "null template renders empty");
        equal("", MessageRenderer.strip(null), "strip null");
        equal("hello", MessageRenderer.strip(ChatColor.RED + "hello"), "strip colors");
    }

    private static void testConfig() {
        DisplayConfig defaults = DisplayConfig.load(new YamlConfiguration());
        equal(DisplayConfig.Mode.AUTO, defaults.mode(), "default mode");
        check(defaults.joinEnabled(), "join enabled by default");
        check(defaults.quitEnabled(), "quit enabled by default");
        equal(DisplayConfig.DEFAULT_JOIN_MESSAGE, defaults.joinMessage(), "default join message");
        equal(DisplayConfig.DEFAULT_QUIT_MESSAGE, defaults.quitMessage(), "default quit message");
        check(defaults.titlesEnabled(), "titles enabled by default");
        equal("", defaults.defaultTitle(), "default title is empty");
        check(defaults.suppressNativeMessages(), "suppress native messages by default");
        equal(20, defaults.localDelayTicks(), "default local delay");
        equal(5, defaults.dedupeSeconds(), "default dedupe");
        check(defaults.logToConsole(), "log to console by default");
        check(!defaults.soundsEnabled(), "sounds disabled by default");
        equal(0.7D, defaults.soundVolume(), "default volume");
        equal(1.0D, defaults.soundPitch(), "default pitch");

        String yaml = "mode: local\n"
                + "server-name: Test\n"
                + "join:\n"
                + "  enabled: false\n"
                + "  message: '&eJ %player%'\n"
                + "quit:\n"
                + "  enabled: true\n"
                + "  message: '&cQ'\n"
                + "titles:\n"
                + "  enabled: true\n"
                + "  default: '&7Default '\n"
                + "  entries:\n"
                + "    - permission: group.vip\n"
                + "      priority: 100\n"
                + "      text: '&6VIP '\n"
                + "    - permission: group.admin\n"
                + "      priority: 200\n"
                + "      text: '&cADMIN '\n"
                + "    - permission: ''\n"
                + "      priority: 10\n"
                + "      text: '&7P '\n"
                + "suppress-native-messages: false\n"
                + "local-delay-ticks: 999\n"
                + "dedupe-seconds: -5\n"
                + "log-to-console: false\n"
                + "sounds:\n"
                + "  enabled: true\n"
                + "  join: level_up\n"
                + "  quit: bad\n"
                + "  volume: 3.0\n"
                + "  pitch: 0.1\n";

        DisplayConfig config = DisplayConfig.load(
                YamlConfiguration.loadConfiguration(new StringReader(yaml)));
        equal(DisplayConfig.Mode.LOCAL, config.mode(), "custom mode");
        equal("Test", config.serverName(), "server name");
        check(!config.joinEnabled(), "join disabled");
        equal("&eJ %player%", config.joinMessage(), "custom join message");
        check(config.quitEnabled(), "quit enabled");
        equal("&cQ", config.quitMessage(), "custom quit message");
        check(config.titlesEnabled(), "titles enabled");
        equal("&7Default ", config.defaultTitle(), "custom default title");
        check(!config.suppressNativeMessages(), "native messages kept");
        equal(200, config.localDelayTicks(), "delay clamped to 200");
        equal(0, config.dedupeSeconds(), "dedupe clamped to 0");
        check(!config.logToConsole(), "console logging disabled");
        check(config.soundsEnabled(), "sounds enabled");
        equal("level_up", config.joinSound(), "join sound");
        equal("bad", config.quitSound(), "quit sound");
        equal(1.0D, config.soundVolume(), "volume clamped to 1.0");
        equal(0.5D, config.soundPitch(), "pitch clamped to 0.5");

        List<DisplayConfig.TitleEntry> entries = config.titleEntries();
        equal(3, entries.size(), "three title entries");
        equal("group.admin", entries.get(0).permission(), "highest priority first");
        equal(200, entries.get(0).priority(), "admin priority");
        equal("group.vip", entries.get(1).permission(), "vip second");
        equal("", entries.get(2).permission(), "fallback last");
    }

    private static void testShippedConfig() {
        File file = new File("src/main/resources/config.yml");
        if (!file.isFile()) {
            return;
        }

        DisplayConfig config = DisplayConfig.load(YamlConfiguration.loadConfiguration(file));
        equal(DisplayConfig.Mode.AUTO, config.mode(), "shipped config mode");
        check(config.joinEnabled(), "shipped config join enabled");
        check(config.quitEnabled(), "shipped config quit enabled");
        check(config.titlesEnabled(), "shipped config titles enabled");
        equal("", config.defaultTitle(), "shipped config default title");
        check(config.suppressNativeMessages(), "shipped config suppresses native messages");
        equal(20, config.localDelayTicks(), "shipped config local delay");
        equal(5, config.dedupeSeconds(), "shipped config dedupe");
        check(!config.soundsEnabled(), "shipped config sounds disabled");
        equal(2, config.titleEntries().size(), "shipped config has two active title rules");
    }

    private static byte[] event(int version, int type, UUID playerId, String name, int online) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(version);
            out.writeByte(type);
            out.writeLong(playerId.getMostSignificantBits());
            out.writeLong(playerId.getLeastSignificantBits());
            out.writeUTF(name);
            out.writeInt(online);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String repeat(char value, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(value);
        }
        return builder.toString();
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " expected=<" + expected + "> actual=<" + actual + ">");
        }
    }
}
