package com.minigamecombat;

import com.hub.diagnostics.Failures;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Projectile;

import java.lang.reflect.Method;

/**
 * Paper 26.2 的 CraftEntity.teleport 在生成前拒绝未登记实体，EntityAddToWorldEvent
 * 又处于区段锁内，届时移动会报错。只在物品发射事件中调整尚未加入世界的实体。
 * 不改全局实体逻辑。版本不符时保留原生出手点，其余规则仍生效。
 */
final class LaunchOrigin {
    private Method handle;
    private Method snap;

    LaunchOrigin() {
        try {
            if (!"26.2".equals(Bukkit.getMinecraftVersion())) {
                throw new UnsupportedOperationException("未校验的服务端版本 " + Bukkit.getMinecraftVersion());
            }
            Class<?> craft = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity");
            handle = craft.getMethod("getHandle");
            snap = handle.getReturnType().getMethod("snapTo", double.class, double.class, double.class);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            Failures.recordAndWarn("MiniGameCombat.沿用原生发射点", ex);
        }
    }

    void moveBeforeSpawn(Projectile projectile, Location origin) {
        if (snap == null || projectile.isInWorld() || projectile.getWorld() != origin.getWorld()) {
            return;
        }
        try {
            snap.invoke(handle.invoke(projectile), origin.getX(), origin.getY(), origin.getZ());
        } catch (ReflectiveOperationException | RuntimeException ex) {
            snap = null;
            Failures.recordAndWarn("MiniGameCombat.沿用原生发射点", ex);
        }
    }
}
