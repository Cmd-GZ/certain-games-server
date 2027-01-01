package com.disaster;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** 一个场地的规则（全局默认 + arenas.&lt;名&gt; 的覆盖）。 */
public final class DisasterArenaSettings {

    private int minPlayers;
    private int maxPlayers;
    private int gameSeconds;
    private int firstDelaySeconds;
    private int intervalSeconds;
    private int intervalJitterSeconds;
    private int maxSimultaneous;
    private int maxDurationSeconds;
    private int blocksPerPulse;
    private int entitiesPerDisaster;
    private int regionMargin;
    private boolean partyMode;

    private final Map<String, Boolean> enabled = new HashMap<>();
    private final Map<String, Integer> weights = new HashMap<>();
    private final Map<String, Integer> triggers = new HashMap<>();
    private final Map<String, Integer> durations = new HashMap<>();
    private final Map<String, Double> multipliers = new HashMap<>();
    private final Map<String, Double> damageMultipliers = new HashMap<>();
    private final Map<String, Double> powerMultipliers = new HashMap<>();
    private final Map<String, Boolean> persistent = new HashMap<>();
    private final Map<String, Integer> earliest = new HashMap<>();
    private final Map<String, Map<String, Object>> extras = new HashMap<>();
    private final Map<String, String> descriptions = new HashMap<>();
    private final Map<String, String> broadcasts = new HashMap<>();
    private final Set<String> onlyEnabled = new LinkedHashSet<>();

    public DisasterArenaSettings(FileConfiguration root, FileConfiguration disasters,
                                 ConfigurationSection arena) {
        minPlayers = readInt(arena, "min-players", root.getInt("min-players", 2));
        maxPlayers = readInt(arena, "max-players", root.getInt("max-players", 12));
        gameSeconds = readInt(arena, "game-seconds", root.getInt("game-seconds", 300));
        firstDelaySeconds = readInt(arena, "first-disaster-delay-seconds",
                root.getInt("first-disaster-delay-seconds", 10));
        intervalSeconds = readInt(arena, "disaster-interval-seconds",
                root.getInt("disaster-interval-seconds", 15));
        intervalJitterSeconds = readInt(arena, "disaster-interval-jitter-seconds",
                root.getInt("disaster-interval-jitter-seconds", 5));
        maxSimultaneous = readInt(arena, "max-simultaneous", root.getInt("max-simultaneous", 2));
        maxDurationSeconds = readInt(arena, "max-duration-seconds", root.getInt("max-duration-seconds", 30));
        blocksPerPulse = readInt(arena, "blocks-per-pulse", root.getInt("blocks-per-pulse", 64));
        entitiesPerDisaster = readInt(arena, "entities-per-disaster",
                root.getInt("entities-per-disaster", 800));
        regionMargin = readInt(arena, "region-margin", root.getInt("region-margin", 3));
        partyMode = readBool(arena, "party-mode", root.getBoolean("party-mode", false));

        if (arena != null && arena.isList("enabled-disasters")) {
            onlyEnabled.addAll(arena.getStringList("enabled-disasters"));
        }
        readDisasterSection(disasters.getConfigurationSection("disasters"));
        if (arena != null) {
            readDisasterSection(arena.getConfigurationSection("disasters"));
        }
        ConfigurationSection descriptionSection =
                disasters.getConfigurationSection("descriptions");
        if (descriptionSection != null) {
            for (String id : descriptionSection.getKeys(false)) {
                String text = descriptionSection.getString(id);
                if (text != null && !text.isBlank()) {
                    descriptions.put(id, text);
                }
            }
        }
        ConfigurationSection broadcastSection =
                disasters.getConfigurationSection("broadcasts");
        if (broadcastSection != null) {
            for (String id : broadcastSection.getKeys(false)) {
                String text = broadcastSection.getString(id);
                if (text != null && !text.isBlank()) {
                    broadcasts.put(id, text);
                }
            }
        }
    }

    /** 灾难降临时的开场聊天播报：disasters.yml 的 broadcasts.<id> 可覆盖，缺省用代码里的原文。 */
    public String getBroadcast(String id, String fallback) {
        String text = broadcasts.get(id);
        return text != null ? text : fallback;
    }

    /** 灾难降临时的效果说明：优先读 disasters.yml 的 descriptions，没有就用代码里的默认文案。 */
    public String getDescription(String id) {
        String text = descriptions.get(id);
        return text != null ? text : com.disaster.disaster.DisasterRegistry.description(id);
    }

    private void readDisasterSection(ConfigurationSection section) {
        if (section == null) {
            return;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }
            if (entry.isSet("enabled")) {
                enabled.put(id, entry.getBoolean("enabled"));
            }
            if (entry.isSet("weight")) {
                weights.put(id, entry.getInt("weight"));
            }
            if (entry.isSet("max-triggers")) {
                triggers.put(id, entry.getInt("max-triggers"));
            }
            if (entry.isSet("duration-seconds")) {
                durations.put(id, entry.getInt("duration-seconds"));
            }
            if (entry.isSet("multiplier")) {
                multipliers.put(id, entry.getDouble("multiplier"));
            }
            if (entry.isSet("damage-multiplier")) {
                damageMultipliers.put(id, entry.getDouble("damage-multiplier"));
            }
            if (entry.isSet("power-multiplier")) {
                powerMultipliers.put(id, entry.getDouble("power-multiplier"));
            }
            if (entry.isSet("persistent")) {
                persistent.put(id, entry.getBoolean("persistent"));
            }
            if (entry.isSet("earliest-seconds")) {
                earliest.put(id, entry.getInt("earliest-seconds"));
            }
            Map<String, Object> extra = new HashMap<>();
            for (String key : entry.getKeys(false)) {
                if (Set.of("enabled", "weight", "max-triggers", "duration-seconds",
                        "multiplier", "damage-multiplier", "power-multiplier",
                        "persistent", "earliest-seconds").contains(key)) {
                    continue;
                }
                extra.put(key, entry.get(key));
            }
            if (!extra.isEmpty()) {
                extras.put(id, extra);
            }
        }
    }

    private static int readInt(ConfigurationSection sec, String key, int fallback) {
        return sec != null && sec.isSet(key) ? sec.getInt(key) : fallback;
    }

    private static boolean readBool(ConfigurationSection sec, String key, boolean fallback) {
        return sec != null && sec.isSet(key) ? sec.getBoolean(key) : fallback;
    }

    // ---------- getters ----------

    public int getMinPlayers() {
        return Math.max(1, minPlayers);
    }

    public int getMaxPlayers() {
        return Math.max(getMinPlayers(), maxPlayers);
    }

    public int getGameSeconds() {
        return Math.max(30, gameSeconds);
    }

    public int getFirstDelaySeconds() {
        return Math.max(0, firstDelaySeconds);
    }

    public int getIntervalSeconds() {
        return Math.max(3, intervalSeconds);
    }

    public int getMaxSimultaneous() {
        return Math.max(1, maxSimultaneous);
    }

    public int getBlocksPerPulse() {
        return Math.max(1, blocksPerPulse);
    }

    public int getEntitiesPerDisaster() {
        return Math.max(4, entitiesPerDisaster);
    }

    public int getRegionMargin() {
        return Math.max(0, regionMargin);
    }

    public boolean isPartyMode() {
        return partyMode;
    }

    public long nextIntervalMs(Random random) {
        int base = getIntervalSeconds();
        int jitter = Math.max(0, intervalJitterSeconds);
        int delta = jitter == 0 ? 0 : random.nextInt(jitter * 2 + 1) - jitter;
        return Math.max(3, base + delta) * 1000L;
    }

    public boolean isDisasterEnabled(String id) {
        if (!onlyEnabled.isEmpty()) {
            return onlyEnabled.contains(id);
        }
        Boolean value = enabled.get(id);
        return value == null || value;
    }

    public int getWeight(String id, int fallback) {
        return Math.max(1, weights.getOrDefault(id, fallback));
    }

    /** 0 = 不限次数；这里换成 Integer.MAX_VALUE，调用方直接比较即可。 */
    public int getMaxTriggers(String id) {
        int value = triggers.getOrDefault(id, 0);
        return value <= 0 ? Integer.MAX_VALUE : value;
    }

    /** 这个灾难在开局多少秒之后才允许出现（0 = 不限）。 */
    public int getEarliestSeconds(String id) {
        return Math.max(0, earliest.getOrDefault(id, 0));
    }

    public int getDurationSeconds(String id, int fallback) {
        int value = durations.getOrDefault(id, fallback);
        return Math.max(1, Math.min(Math.max(1, maxDurationSeconds), value));
    }

    /** 单个灾难的数量倍率（config 的 disasters.<id>.multiplier，默认 1.0）。 */
    public double getMultiplier(String id) {
        return Math.max(0.0, multipliers.getOrDefault(id, 1.0));
    }

    /** 单个灾难的伤害倍率（config 的 disasters.<id>.damage-multiplier，默认 1.0）。 */
    public double getDamageMultiplier(String id) {
        return Math.max(0.0, damageMultipliers.getOrDefault(id, 1.0));
    }

    /** 单个灾难的爆炸破坏倍率（config 的 disasters.<id>.power-multiplier，默认 1.0）。 */
    public double getPowerMultiplier(String id) {
        return Math.max(0.0, powerMultipliers.getOrDefault(id, 1.0));
    }

    /** 是否持续到对局结束（config 的 disasters.<id>.persistent）。 */
    public boolean isPersistent(String id) {
        return persistent.getOrDefault(id, false);
    }

    /** 读该灾难的自定义整数参数（如 rise-interval-seconds / blocks-per-pulse）。 */
    public int getExtraInt(String id, String key, int fallback) {
        Object value = extras.getOrDefault(id, Map.of()).get(key);
        return value instanceof Number number ? number.intValue() : fallback;
    }

    public double getExtraDouble(String id, String key, double fallback) {
        Object value = extras.getOrDefault(id, Map.of()).get(key);
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    public List<String> describeEnabled() {
        List<String> out = new ArrayList<>();
        for (String id : onlyEnabled) {
            out.add(id);
        }
        return out;
    }
}
