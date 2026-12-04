package dev.lead.joinquitdisplay;

import org.bukkit.ChatColor;

/**
 * Renders a configured message template for a 1.8.8 client.
 *
 * <p>Only classic {@code &} color/format codes are supported. The 1.8.8 chat protocol has no
 * RGB color support, so {@code &#RRGGBB} is intentionally not accepted.
 *
 * <p>Supported placeholders: {@code %player%}, {@code %displayname%}, {@code %title%},
 * {@code %online%}, {@code %server_online%}, {@code %world%}, {@code %server%}.
 */
final class MessageRenderer {

    /**
     * Applies the legacy color codes after placeholder substitution for the template itself.
     * Player-controlled values are inserted afterwards so a name containing {@code &} cannot
     * inject formatting codes.
     */
    String render(
            String template,
            String playerName,
            String displayName,
            String title,
            int online,
            int serverOnline,
            String world,
            String serverName) {
        String effective = template == null ? "" : template;
        if (!effective.contains("%title%") && effective.contains("%player%")) {
            // Backwards compatibility with the old JoinQuitDisplay configuration: when a user
            // writes only %player%, the title prefix is inserted automatically.
            effective = effective.replace("%player%", "%title%%player%");
        }

        String rendered = color(effective);
        rendered = rendered.replace("%player%", safe(playerName));
        rendered = rendered.replace("%displayname%", color(safe(displayName)));
        rendered = rendered.replace("%online%", Integer.toString(Math.max(0, online)));
        rendered = rendered.replace("%server_online%", Integer.toString(Math.max(0, serverOnline)));
        rendered = rendered.replace("%world%", safe(world));
        rendered = rendered.replace("%server%", safe(serverName));
        rendered = rendered.replace("%title%", title == null ? "" : color(title));
        return rendered;
    }

    /** Renders a title prefix. Unlike a full message, no implicit title insertion is needed. */
    String renderTitle(
            String template,
            String playerName,
            String displayName,
            String world,
            String serverName) {
        String rendered = color(template);
        rendered = rendered.replace("%player%", safe(playerName));
        rendered = rendered.replace("%displayname%", color(safe(displayName)));
        rendered = rendered.replace("%world%", safe(world));
        rendered = rendered.replace("%server%", safe(serverName));
        return rendered;
    }

    static String color(String input) {
        return ChatColor.translateAlternateColorCodes('&', input == null ? "" : input);
    }

    static String strip(String input) {
        return ChatColor.stripColor(input == null ? "" : input);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
