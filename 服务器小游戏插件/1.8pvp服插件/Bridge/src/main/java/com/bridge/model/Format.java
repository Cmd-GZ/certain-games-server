package com.bridge.model;

/**
 * 竞技模式：队伍人数决定 1v1 / 2v2 / 4v4。
 * <p>
 * 同一张地图同时支持三种模式(地图只需要配置两侧出生点，按人数取前 N 个)。
 */
public enum Format {

    SOLO("1v1", "单挑", 1),
    DUO("2v2", "双人", 2),
    QUAD("4v4", "四人", 4);

    private final String id;
    private final String display;
    private final int teamSize;

    Format(String id, String display, int teamSize) {
        this.id = id;
        this.display = display;
        this.teamSize = teamSize;
    }

    public String id() {
        return id;
    }

    public String display() {
        return display;
    }

    public int teamSize() {
        return teamSize;
    }

    /** 最多玩家数(两边)。 */
    public int maxPlayers() {
        return teamSize * 2;
    }

    public static Format fromId(String id) {
        if (id == null) {
            return null;
        }
        String normalized = id.trim().toLowerCase();
        for (Format format : values()) {
            if (format.id.equals(normalized) || format.name().equalsIgnoreCase(normalized)
                    || format.display.equals(normalized)) {
                return format;
            }
        }
        if ("1v1".equals(normalized) || "solo".equals(normalized) || "1".equals(normalized)) {
            return SOLO;
        }
        if ("2v2".equals(normalized) || "duo".equals(normalized) || "2".equals(normalized)) {
            return DUO;
        }
        if ("4v4".equals(normalized) || "quad".equals(normalized) || "4".equals(normalized)) {
            return QUAD;
        }
        return null;
    }
}
