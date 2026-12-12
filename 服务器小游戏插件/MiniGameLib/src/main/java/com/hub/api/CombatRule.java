package com.hub.api;

/** 单局战斗机制。世界规则 pvp 和会话裁决仍决定能否互相伤害。 */
public enum CombatRule {
    DEFAULT("default", "原生 26.2"),
    LEGACY_1_8("legacy-1.8", "旧版 1.8");

    private final String id;
    private final String label;

    CombatRule(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() { return id; }
    public String label() { return label; }

    public static CombatRule parse(String id) {
        for (CombatRule rule : values()) {
            if (rule.id.equalsIgnoreCase(id)) {
                return rule;
            }
        }
        throw new IllegalArgumentException("未知战斗规则 " + id + "，可选 default、legacy-1.8");
    }
}
