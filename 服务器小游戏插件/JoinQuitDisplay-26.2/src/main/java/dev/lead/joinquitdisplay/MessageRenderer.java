package dev.lead.joinquitdisplay;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Renders the same {@code &}-based templates as the 1.8.8 build, but produces Adventure
 * components so Paper 26.2 can use RGB colours and modern chat.
 *
 * <p>Supported codes: {@code &0-&f}, {@code &k-&o}, {@code &r}, {@code &#rrggbb} and the
 * unusual {@code &x&r&r&g&g&b&b} form. Player-supplied values are inserted as literal text
 * after parsing, so a player name cannot inject colour codes. The title arrives as an
 * already-built component (from PlayerTitles or from the config parser), so its own colours
 * and decorations are preserved verbatim.
 */
final class MessageRenderer {

    private static final String TOKEN_PLAYER = "\u0000jqd-player\u0000";
    private static final String TOKEN_DISPLAY_NAME = "\u0000jqd-display\u0000";
    private static final String TOKEN_TITLE = "\u0000jqd-title\u0000";
    private static final String TOKEN_WORLD = "\u0000jqd-world\u0000";
    private static final String TOKEN_SERVER = "\u0000jqd-server\u0000";

    private static final TextColor[] COLOURS = {
        NamedTextColor.BLACK,
        NamedTextColor.DARK_BLUE,
        NamedTextColor.DARK_GREEN,
        NamedTextColor.DARK_AQUA,
        NamedTextColor.DARK_RED,
        NamedTextColor.DARK_PURPLE,
        NamedTextColor.GOLD,
        NamedTextColor.GRAY,
        NamedTextColor.DARK_GRAY,
        NamedTextColor.BLUE,
        NamedTextColor.GREEN,
        NamedTextColor.AQUA,
        NamedTextColor.RED,
        NamedTextColor.LIGHT_PURPLE,
        NamedTextColor.YELLOW,
        NamedTextColor.WHITE
    };

    Component render(
            String template,
            String playerName,
            String displayName,
            Component title,
            int online,
            int serverOnline,
            String world,
            String serverName) {
        return render(template, playerName, displayName, title, online, serverOnline,
                world, serverName, true);
    }

    /**
     * Substitutes the title placeholders without parsing colours yet. The result is rendered as
     * part of the join/quit message, where {@code %title%} is inserted as its own component.
     */
    String renderTitleRaw(
            String template, String playerName, String displayName, String world, String serverName) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        return template
                .replace("%player%", literal(playerName))
                .replace("%displayname%", literal(displayName))
                .replace("%world%", literal(world))
                .replace("%server%", literal(serverName));
    }

    private Component render(
            String template,
            String playerName,
            String displayName,
            Component title,
            int online,
            int serverOnline,
            String world,
            String serverName,
            boolean autoInsertTitle) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }

        if (autoInsertTitle && template.contains("%player%") && !template.contains("%title%")) {
            // Backwards compatibility with 1.8.8 configs that only used %player%.
            template = template.replace("%player%", "%title%%player%");
        }

        String prepared = template
                .replace("%player%", TOKEN_PLAYER)
                .replace("%displayname%", TOKEN_DISPLAY_NAME)
                .replace("%title%", TOKEN_TITLE)
                .replace("%online%", Integer.toString(online))
                .replace("%server_online%", Integer.toString(serverOnline))
                .replace("%world%", TOKEN_WORLD)
                .replace("%server%", TOKEN_SERVER);

        Component rendered = parse(prepared);
        rendered = replace(rendered, TOKEN_PLAYER, Component.text(safe(playerName)));
        rendered = replace(rendered, TOKEN_DISPLAY_NAME, Component.text(safe(displayName)));
        rendered = replace(rendered, TOKEN_TITLE, title == null ? Component.empty() : title);
        rendered = replace(rendered, TOKEN_WORLD, Component.text(safe(world)));
        rendered = replace(rendered, TOKEN_SERVER, Component.text(safe(serverName)));
        return rendered;
    }

    private static Component replace(Component component, String token, Component replacement) {
        return component.replaceText(TextReplacementConfig.builder()
                .matchLiteral(token)
                .replacement(replacement)
                .build());
    }

    /** Parses a legacy {@code &} string into an Adventure component. */
    static Component parse(String input) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }

        String value = input.replace('\u00a7', '&');
        List<Component> parts = new ArrayList<Component>();
        StringBuilder text = new StringBuilder();

        TextColor colour = null;
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;
        boolean strikethrough = false;
        boolean obfuscated = false;

        int index = 0;
        while (index < value.length()) {
            char current = value.charAt(index);
            if (current == '&' && index + 1 < value.length()) {
                char code = Character.toLowerCase(value.charAt(index + 1));

                if (code == '#' && index + 7 < value.length()) {
                    String hex = value.substring(index + 2, index + 8);
                    if (isHex(hex)) {
                        appendPart(parts, text, colour, bold, italic, underline, strikethrough,
                                obfuscated);
                        colour = TextColor.color(Integer.parseInt(hex, 16));
                        bold = italic = underline = strikethrough = obfuscated = false;
                        index += 8;
                        continue;
                    }
                }

                if (code == 'x' && index + 13 < value.length()) {
                    String hex = parseRepeatedHex(value, index);
                    if (hex != null) {
                        appendPart(parts, text, colour, bold, italic, underline, strikethrough,
                                obfuscated);
                        colour = TextColor.color(Integer.parseInt(hex, 16));
                        bold = italic = underline = strikethrough = obfuscated = false;
                        index += 14;
                        continue;
                    }
                }

                if (isColourCode(code)) {
                    appendPart(parts, text, colour, bold, italic, underline, strikethrough,
                            obfuscated);
                    colour = COLOURS[Character.digit(code, 16)];
                    bold = italic = underline = strikethrough = obfuscated = false;
                    index += 2;
                    continue;
                }

                if (isFormatCode(code)) {
                    appendPart(parts, text, colour, bold, italic, underline, strikethrough,
                            obfuscated);
                    switch (code) {
                        case 'k':
                            obfuscated = true;
                            break;
                        case 'l':
                            bold = true;
                            break;
                        case 'm':
                            strikethrough = true;
                            break;
                        case 'n':
                            underline = true;
                            break;
                        case 'o':
                            italic = true;
                            break;
                        default:
                            break;
                    }
                    index += 2;
                    continue;
                }

                if (code == 'r') {
                    appendPart(parts, text, colour, bold, italic, underline, strikethrough,
                            obfuscated);
                    colour = null;
                    bold = italic = underline = strikethrough = obfuscated = false;
                    index += 2;
                    continue;
                }
            }

            text.append(current);
            index++;
        }

        appendPart(parts, text, colour, bold, italic, underline, strikethrough, obfuscated);
        if (parts.isEmpty()) {
            return Component.empty();
        }
        return Component.text().append(parts).build();
    }

    private static void appendPart(
            List<Component> parts,
            StringBuilder text,
            TextColor colour,
            boolean bold,
            boolean italic,
            boolean underline,
            boolean strikethrough,
            boolean obfuscated) {
        if (text.length() == 0) {
            return;
        }

        Style.Builder style = Style.style();
        if (colour != null) {
            style.color(colour);
        }
        style.decoration(TextDecoration.BOLD, state(bold));
        style.decoration(TextDecoration.ITALIC, state(italic));
        style.decoration(TextDecoration.UNDERLINED, state(underline));
        style.decoration(TextDecoration.STRIKETHROUGH, state(strikethrough));
        style.decoration(TextDecoration.OBFUSCATED, state(obfuscated));

        parts.add(Component.text(text.toString(), style.build()));
        text.setLength(0);
    }

    private static TextDecoration.State state(boolean enabled) {
        return enabled ? TextDecoration.State.TRUE : TextDecoration.State.NOT_SET;
    }

    private static boolean isColourCode(char code) {
        return (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f');
    }

    private static boolean isFormatCode(char code) {
        return code == 'k' || code == 'l' || code == 'm' || code == 'n' || code == 'o';
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.digit(value.charAt(i), 16) < 0) {
                return false;
            }
        }
        return value.length() == 6;
    }

    private static String parseRepeatedHex(String value, int start) {
        StringBuilder hex = new StringBuilder(6);
        for (int part = 0; part < 6; part++) {
            int marker = start + 2 + part * 2;
            int digit = marker + 1;
            if (value.charAt(marker) != '&') {
                return null;
            }
            char character = value.charAt(digit);
            if (Character.digit(character, 16) < 0) {
                return null;
            }
            hex.append(character);
        }
        return hex.toString();
    }

    String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    String plain(String legacy) {
        return plain(parse(legacy));
    }

    String strip(String legacy) {
        return plain(legacy);
    }

    /**
     * Inserts a value into a template that will be colour-parsed later. Strip the colour
     * introducer so a display name cannot inject formatting into the title prefix.
     */
    private static String literal(String value) {
        String input = safe(value);
        StringBuilder result = new StringBuilder(input.length());
        for (int index = 0; index < input.length(); index++) {
            char current = input.charAt(index);
            if ((current == '&' || current == '\u00a7') && index + 1 < input.length()) {
                char code = Character.toLowerCase(input.charAt(index + 1));
                if (isColourCode(code) || isFormatCode(code) || code == 'r' || code == '#') {
                    index++;
                    continue;
                }
            }
            result.append(current);
        }
        return result.toString();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
