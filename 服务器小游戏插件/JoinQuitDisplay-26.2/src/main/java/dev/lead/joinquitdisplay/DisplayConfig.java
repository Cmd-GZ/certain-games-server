package dev.lead.joinquitdisplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Immutable snapshot of {@code config.yml}.
 *
 * <p>Kept deliberately free of Bukkit runtime state so it can be reloaded atomically with
 * {@code /jqdisplay reload}.
 */
final class DisplayConfig {

    enum Mode {
        /** Only messages sent by the Velocity plugin are displayed. */
        PROXY,
        /** Only local Paper join/quit events are displayed. */
        LOCAL,
        /** Prefer proxy messages, fall back to local events after a short delay. */
        AUTO;

        static Mode parse(String raw) {
            if (raw == null) {
                return AUTO;
            }
            try {
                return Mode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return AUTO;
            }
        }
    }

    static final String DEFAULT_JOIN_MESSAGE =
            "&a[+] %title%%player% &7加入了服务器 &8| &7在线: &f%online%";
    static final String DEFAULT_QUIT_MESSAGE =
            "&c[-] %title%%player% &7离开了服务器 &8| &7在线: &f%online%";

    private final Mode mode;
    private final String serverName;
    private final boolean joinEnabled;
    private final String joinMessage;
    private final boolean quitEnabled;
    private final String quitMessage;
    private final boolean titlesEnabled;
    private final boolean preferPlayerTitles;
    private final String defaultTitle;
    private final List<TitleEntry> titleEntries;
    private final boolean suppressNativeMessages;
    private final int localDelayTicks;
    private final int dedupeSeconds;
    private final boolean logToConsole;
    private final boolean soundsEnabled;
    private final String joinSound;
    private final String quitSound;
    private final double soundVolume;
    private final double soundPitch;

    private DisplayConfig(
            Mode mode,
            String serverName,
            boolean joinEnabled,
            String joinMessage,
            boolean quitEnabled,
            String quitMessage,
            boolean titlesEnabled,
            boolean preferPlayerTitles,
            String defaultTitle,
            List<TitleEntry> titleEntries,
            boolean suppressNativeMessages,
            int localDelayTicks,
            int dedupeSeconds,
            boolean logToConsole,
            boolean soundsEnabled,
            String joinSound,
            String quitSound,
            double soundVolume,
            double soundPitch) {
        this.mode = mode;
        this.serverName = serverName;
        this.joinEnabled = joinEnabled;
        this.joinMessage = joinMessage;
        this.quitEnabled = quitEnabled;
        this.quitMessage = quitMessage;
        this.titlesEnabled = titlesEnabled;
        this.preferPlayerTitles = preferPlayerTitles;
        this.defaultTitle = defaultTitle;
        this.titleEntries = titleEntries;
        this.suppressNativeMessages = suppressNativeMessages;
        this.localDelayTicks = localDelayTicks;
        this.dedupeSeconds = dedupeSeconds;
        this.logToConsole = logToConsole;
        this.soundsEnabled = soundsEnabled;
        this.joinSound = joinSound;
        this.quitSound = quitSound;
        this.soundVolume = soundVolume;
        this.soundPitch = soundPitch;
    }

    static DisplayConfig load(FileConfiguration config) {
        List<TitleEntry> entries = new ArrayList<TitleEntry>();
        for (Map<?, ?> map : config.getMapList("titles.entries")) {
            if (map == null) {
                continue;
            }

            Object permissionValue = map.get("permission");
            Object textValue = map.get("text");
            String permission = permissionValue == null ? "" : String.valueOf(permissionValue).trim();
            String text = textValue == null ? "" : String.valueOf(textValue);
            if (permission.isEmpty() && text.trim().isEmpty()) {
                continue;
            }

            int priority = 0;
            Object priorityValue = map.get("priority");
            if (priorityValue instanceof Number) {
                priority = ((Number) priorityValue).intValue();
            } else if (priorityValue != null) {
                try {
                    priority = Integer.parseInt(String.valueOf(priorityValue).trim());
                } catch (NumberFormatException ignored) {
                    priority = 0;
                }
            }
            entries.add(new TitleEntry(permission, text, priority));
        }

        Collections.sort(entries, new Comparator<TitleEntry>() {
            @Override
            public int compare(TitleEntry left, TitleEntry right) {
                return Integer.compare(right.priority(), left.priority());
            }
        });

        return new DisplayConfig(
                Mode.parse(config.getString("mode", "auto")),
                trimTo(config.getString("server-name", ""), ""),
                config.getBoolean("join.enabled", true),
                message(config, "join.message", DEFAULT_JOIN_MESSAGE),
                config.getBoolean("quit.enabled", true),
                message(config, "quit.message", DEFAULT_QUIT_MESSAGE),
                config.getBoolean("titles.enabled", true),
                config.getBoolean("titles.prefer-playertitles", true),
                config.getString("titles.default", ""),
                Collections.unmodifiableList(entries),
                config.getBoolean("suppress-native-messages", true),
                clamp(config.getInt("local-delay-ticks", 20), 0, 200),
                clamp(config.getInt("dedupe-seconds", 5), 0, 60),
                config.getBoolean("log-to-console", true),
                config.getBoolean("sounds.enabled", false),
                trimTo(config.getString("sounds.join", "LEVEL_UP"), "LEVEL_UP"),
                trimTo(config.getString("sounds.quit", "NOTE_BASS"), "NOTE_BASS"),
                clamp(config.getDouble("sounds.volume", 0.7D), 0.0D, 1.0D),
                clamp(config.getDouble("sounds.pitch", 1.0D), 0.5D, 2.0D));
    }

    private static String message(FileConfiguration config, String path, String fallback) {
        String value = config.getString(path, fallback);
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String trimTo(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    Mode mode() {
        return mode;
    }

    String serverName() {
        return serverName;
    }

    boolean joinEnabled() {
        return joinEnabled;
    }

    String joinMessage() {
        return joinMessage;
    }

    boolean quitEnabled() {
        return quitEnabled;
    }

    String quitMessage() {
        return quitMessage;
    }

    boolean titlesEnabled() {
        return titlesEnabled;
    }

    boolean preferPlayerTitles() {
        return preferPlayerTitles;
    }

    String defaultTitle() {
        return defaultTitle == null ? "" : defaultTitle;
    }

    List<TitleEntry> titleEntries() {
        return titleEntries;
    }

    boolean suppressNativeMessages() {
        return suppressNativeMessages;
    }

    int localDelayTicks() {
        return localDelayTicks;
    }

    int dedupeSeconds() {
        return dedupeSeconds;
    }

    boolean logToConsole() {
        return logToConsole;
    }

    boolean soundsEnabled() {
        return soundsEnabled;
    }

    String joinSound() {
        return joinSound;
    }

    String quitSound() {
        return quitSound;
    }

    double soundVolume() {
        return soundVolume;
    }

    double soundPitch() {
        return soundPitch;
    }

    /** One permission-gated title prefix. */
    static final class TitleEntry {

        private final String permission;
        private final String text;
        private final int priority;

        TitleEntry(String permission, String text, int priority) {
            this.permission = permission == null ? "" : permission;
            this.text = text == null ? "" : text;
            this.priority = priority;
        }

        String permission() {
            return permission;
        }

        String text() {
            return text;
        }

        int priority() {
            return priority;
        }
    }
}
