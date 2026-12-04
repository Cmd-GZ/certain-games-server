package dev.lead.joinquitdisplay;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.StringReader;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Dependency-free component tests. Run with JDK 25 and the Paper API jars on the classpath:
 *
 * <pre>
 * java -cp "target/classes;target/test-classes;&lt;paper-libs&gt;/*" \
 *      dev.lead.joinquitdisplay.DisplayComponentTest
 * </pre>
 */
public final class DisplayComponentTest {

    private static int checks;

    private DisplayComponentTest() {
    }

    public static void main(String[] args) throws Exception {
        testEventDecode();
        testLegacyColours();
        testHexColours();
        testRender();
        testTitleComponentColours();
        testTitleRaw();
        testDefaults();
        System.out.println("DisplayComponentTest OK (" + checks + " checks)");
    }

    private static void testEventDecode() throws Exception {
        byte[] join = event(1, 1, "Steve", 42);
        DisplayEvent decoded = DisplayEvent.decode(join);
        check(decoded != null, "join event decodes");
        check(decoded.type() == DisplayEvent.Type.JOIN, "join type");
        check("Steve".equals(decoded.playerName()), "join name");
        check(decoded.online() == 42, "join online");
        check(decoded.playerId().equals(java.util.UUID.fromString(
                "00112233-4455-6677-8899-aabbccddeeff")), "join uuid");

        check(DisplayEvent.decode(event(1, 3, "Alex", 7)).type() == DisplayEvent.Type.SWITCH,
                "switch type");
        check(DisplayEvent.decode(event(2, 1, "Alex", 7)) == null, "bad version rejected");
        check(DisplayEvent.decode(new byte[] {1, 2}) == null, "truncated rejected");
        check(DisplayEvent.decode(event(1, 9, "Alex", 7)) == null, "bad type rejected");
    }

    private static void testLegacyColours() {
        Component component = MessageRenderer.parse("&aHello &lWorld&r!");
        check("Hello World!".equals(plain(component)), "legacy plain text");
        check(TextColor.color(0x55FF55).equals(firstChild(component).color()),
                "legacy green colour");
        check(TextColor.color(0xFFFFFF).equals(lastChild(component).color())
                || lastChild(component).color() == null, "reset colour");
    }

    private static void testHexColours() {
        Component direct = MessageRenderer.parse("&#12AB34X");
        check(TextColor.color(0x12AB34).equals(firstChild(direct).color()), "direct hex colour");

        Component repeated = MessageRenderer.parse("&x&1&2&A&B&3&4X");
        check(TextColor.color(0x12AB34).equals(firstChild(repeated).color()), "repeated hex colour");
    }

    private static void testRender() {
        MessageRenderer renderer = new MessageRenderer();
        Component message = renderer.render(
                "&a[+] %title%%player% &7online %online%/%server_online%",
                "Steve", "Steve", MessageRenderer.parse("&6[VIP] "), 7, 3, "world", "Lobby");
        check("[+] [VIP] Steve online 7/3".equals(plain(message)), "render placeholders");

        Component auto = renderer.render(
                "&a[+] %player%", "Steve", "Steve", MessageRenderer.parse("&6[VIP] "),
                7, 3, "world", "Lobby");
        check("[+] [VIP] Steve".equals(plain(auto)), "auto insert title");

        Component injection = renderer.render(
                "&a[+] %title%%player%", "&cBad", "&cBad", MessageRenderer.parse("&6[VIP] "),
                7, 3, "world", "Lobby");
        check("[+] [VIP] &cBad".equals(plain(injection)), "player value is literal");

        Component noTitle = renderer.render(
                "&a[+] %player%", "Steve", "Steve", Component.empty(), 7, 3, "world", "Lobby");
        check("[+] Steve".equals(plain(noTitle)), "empty title auto insert");
    }

    private static void testTitleComponentColours() {
        MessageRenderer renderer = new MessageRenderer();
        Component title = Component.text("[", NamedTextColor.GOLD)
                .append(Component.text("VIP", NamedTextColor.AQUA))
                .append(Component.text("]", NamedTextColor.GOLD));
        Component message = renderer.render(
                "&a[+] %title%%player%", "Steve", "Steve", title, 7, 3, "world", "Lobby");
        check("[+] [VIP]Steve".equals(plain(message)), "component title rendered");
        check(NamedTextColor.AQUA.equals(colourOf(message, "VIP")), "component title colour kept");
    }

    private static void testTitleRaw() {
        MessageRenderer renderer = new MessageRenderer();
        String raw = renderer.renderTitleRaw(
                "&6[%displayname%] &e%server% ", "Steve", "&cSteve", "world", "Lobby");
        check("&6[Steve] &eLobby ".equals(raw), "title raw keeps colour and strips injection");
    }

    private static void testDefaults() {
        String yaml = String.join("\n",
                "mode: auto",
                "join:",
                "  enabled: true",
                "  message: \"&a[+] %title%%player%\"",
                "titles:",
                "  enabled: true",
                "  prefer-playertitles: false",
                "  entries:",
                "    - permission: group.vip",
                "      priority: 100",
                "      text: \"&6[VIP] \"",
                "    - permission: group.admin",
                "      priority: 200",
                "      text: \"&c[Admin] \"",
                "sounds:",
                "  enabled: false");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new StringReader(yaml));
        DisplayConfig loaded = DisplayConfig.load(config);
        check(loaded.mode() == DisplayConfig.Mode.AUTO, "default mode");
        check(loaded.localDelayTicks() == 20, "default local delay");
        check(loaded.dedupeSeconds() == 5, "default dedupe");
        check(loaded.titleEntries().size() == 2, "title entry count");
        check(!loaded.preferPlayerTitles(), "prefer playertitles loaded");
        check("group.admin".equals(loaded.titleEntries().get(0).permission()),
                "title entries sorted by priority");
        check(loaded.joinMessage().equals("&a[+] %title%%player%"), "join message loaded");
    }

    private static byte[] event(int version, int type, String name, int online) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(version);
        out.writeByte(type);
        out.writeLong(0x0011223344556677L);
        out.writeLong(0x8899AABBCCDDEEFFL);
        out.writeUTF(name);
        out.writeInt(online);
        out.flush();
        return bytes.toByteArray();
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static TextColor colourOf(Component component, String text) {
        if (component.children().isEmpty() && text.equals(plain(component))) {
            return component.color();
        }
        for (Component child : component.children()) {
            TextColor colour = colourOf(child, text);
            if (colour != null) {
                return colour;
            }
        }
        return null;
    }

    private static Component firstChild(Component component) {
        List<Component> children = component.children();
        return children.isEmpty() ? component : children.get(0);
    }

    private static Component lastChild(Component component) {
        List<Component> children = component.children();
        return children.isEmpty() ? component : children.get(children.size() - 1);
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) {
            throw new AssertionError("FAILED: " + name);
        }
    }
}
