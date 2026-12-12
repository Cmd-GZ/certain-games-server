package com.hub.api;

import com.hub.diagnostics.Failures;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** 游戏默认值由读取 plugin.yml 的注册表发布。规则实现可选，原生模式不需要插件。 */
public final class CombatRules {
    public interface Engine {
        boolean supports(CombatRule rule);
        void refresh(Player player);
    }

    private static volatile Map<String, String> defaults = Map.of();
    private static Engine engine;

    private CombatRules() {}

    public static void setDefaults(Map<String, String> declarations) {
        defaults = Map.copyOf(declarations);
    }

    public static CombatRule resolve(String game, String override) {
        String key = game == null ? "" : game.toLowerCase(Locale.ROOT);
        String value = override == null ? defaults.getOrDefault(key, CombatRule.DEFAULT.id()) : override;
        return CombatRule.parse(value);
    }

    public static void register(Engine provider) {
        if (engine != null && engine != provider) {
            throw new IllegalStateException("只能有一个战斗规则实现");
        }
        engine = Objects.requireNonNull(provider);
    }

    public static void unregister(Engine provider) {
        if (engine == provider) {
            engine = null;
        }
    }

    public static boolean available(CombatRule rule) {
        return rule == CombatRule.DEFAULT || engine != null && engine.supports(rule);
    }

    public static void refresh(java.util.UUID id) {
        if (engine != null) {
            refresh(org.bukkit.Bukkit.getPlayer(id));
        }
    }

    /** 切换叶子会话或对局阶段后立即重算，不能等下一次伤害事件才恢复。 */
    public static void refresh(Player player) {
        if (engine != null && player != null) {
            try {
                engine.refresh(player);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("CombatRules.同步/" + player.getName(), ex);
            }
        }
    }
}
