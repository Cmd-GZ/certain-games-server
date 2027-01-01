package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Bat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 蝙蝠大军：刷一批蝙蝠，各自锁定一个玩家（每个玩家最多 max-per-player 只），
 * 飞到头顶贴着并拉扯、扣血；玩家攻击蝙蝠会把它赶走一段时间。
 */
public class BatArmyDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("bat-army", "蝙蝠大军", 20, 6,
            "explosive-sheep");

    private static final class Flee {
        final UUID player;
        final long until;

        Flee(UUID player, long until) {
            this.player = player;
            this.until = until;
        }
    }

    /** 被玩家打过的蝙蝠会躲开该玩家一段时间（跨实例共享）。 */
    private static final Map<UUID, Flee> FLEE = new ConcurrentHashMap<>();

    private BukkitTask task;
    private final List<UUID> bats = new ArrayList<>();
    /** 每只蝙蝠锁定的玩家（分散分配，不会全挤一个人）。 */
    private final Map<UUID, UUID> assignment = new HashMap<>();
    private final Map<UUID, Long> lastDamageMs = new HashMap<>();
    private final Map<UUID, Long> lastPullMs = new HashMap<>();
    private final Map<UUID, Vector> grabDir = new HashMap<>();
    private final Map<UUID, Float> grabbedWalkSpeed = new HashMap<>();
    private int damageCooldownMs = 1000;
    private double speed = 0.25;
    private double fleeSpeed = 0.6;
    private double pullStrength = 0.2;
    private int maxPerPlayer = 2;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    public static void markFlee(Bat bat, Player player, int seconds) {
        if (bat == null || player == null) {
            return;
        }
        FLEE.put(bat.getUniqueId(), new Flee(player.getUniqueId(),
                System.currentTimeMillis() + Math.max(1, seconds) * 1000L));
    }

    @Override
    public void start(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        bats.clear();
        FLEE.clear();
        assignment.clear();
        lastDamageMs.clear();
        lastPullMs.clear();
        grabDir.clear();
        damageCooldownMs = Math.max(200, (int) (ctx.extraDouble("damage-cooldown-seconds", 1.0) * 1000));
        speed = Math.max(0.05, ctx.extraDouble("speed", 0.25));
        fleeSpeed = Math.max(0.1, ctx.extraDouble("flee-speed", 0.6));
        pullStrength = Math.max(0.0, ctx.extraDouble("pull-strength", 0.2));
        maxPerPlayer = Math.max(1, ctx.extraInt("max-per-player", 2));
        int count = Math.max(1, ctx.extraInt("count", 30));
        for (int i = 0; i < count && ctx.spawnedCount() < ctx.entityCap(); i++) {
            Location ground = ctx.randomGround(2.0);
            if (ground == null) {
                continue;
            }
            Location spawn = ground.clone().add(0.0, 2.0 + ctx.random().nextDouble(3.0), 0.0);
            Bat bat = world.spawn(spawn, Bat.class, entity -> {
                entity.setAwake(true);
                entity.setPersistent(true);
            });
            ctx.track(bat);
            bats.add(bat.getUniqueId());
        }
        ctx.announce("&8&l蝙蝠大军 &7笼罩了场地，别让它们贴上来！");
        task = ctx.repeat(() -> tick(ctx), 1L, 1L);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 追踪逻辑在每 tick 的任务里
    }

    @Override
    public void stop(DisasterContext ctx) {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : new ArrayList<>(bats)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
            ctx.untrack(id);
            FLEE.remove(id);
        }
        bats.clear();
        assignment.clear();
        lastDamageMs.clear();
        lastPullMs.clear();
        grabDir.clear();
        for (Map.Entry<UUID, Float> entry : grabbedWalkSpeed.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && ctx.arena().isInGame(entry.getKey())) {
                player.setWalkSpeed(entry.getValue());
            }
        }
        grabbedWalkSpeed.clear();
    }

    private void tick(DisasterContext ctx) {
        if (!ctx.arena().isLive()) {
            if (task != null) {
                task.cancel();
                task = null;
            }
            return;
        }
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        long now = System.currentTimeMillis();
        double damage = ctx.extraDouble("damage", 1.0);
        List<Player> alive = new ArrayList<>(ctx.alive());

        // 先统计每个玩家身上已经分配了几只蝙蝠
        Map<UUID, Integer> load = new LinkedHashMap<>();
        for (UUID batId : bats) {
            UUID targetId = assignment.get(batId);
            if (targetId == null) {
                continue;
            }
            Player target = Bukkit.getPlayer(targetId);
            if (target == null || !alive.contains(target)) {
                assignment.remove(batId);
                continue;
            }
            load.merge(targetId, 1, Integer::sum);
        }

        Set<UUID> grabbedNow = new HashSet<>();
        Set<UUID> pulledNow = new HashSet<>();
        Iterator<UUID> iterator = bats.iterator();
        while (iterator.hasNext()) {
            UUID id = iterator.next();
            Entity entity = Bukkit.getEntity(id);
            if (!(entity instanceof Bat bat) || !bat.isValid() || bat.isDead()) {
                iterator.remove();
                ctx.untrack(id);
                FLEE.remove(id);
                assignment.remove(id);
                continue;
            }
            Flee flee = FLEE.get(id);
            if (flee != null && now < flee.until) {
                Player scared = Bukkit.getPlayer(flee.player);
                if (scared != null && scared.getWorld() == world) {
                    Vector away = bat.getLocation().toVector()
                            .subtract(scared.getLocation().toVector());
                    if (away.lengthSquared() < 0.01) {
                        away = new Vector(1.0, 0.2, 0.0);
                    }
                    Location next = bat.getLocation().add(away.normalize().multiply(fleeSpeed));
                    next.setYaw(bat.getLocation().getYaw());
                    bat.teleport(next);
                    continue;
                }
                FLEE.remove(id);
            } else if (flee != null) {
                FLEE.remove(id);
            }

            UUID targetId = assignment.get(id);
            Player target = targetId == null ? null : Bukkit.getPlayer(targetId);
            if (target == null || !alive.contains(target)) {
                target = pickTarget(ctx, alive, load);
                if (target == null) {
                    wander(bat, world);
                    continue;
                }
                assignment.put(id, target.getUniqueId());
                load.merge(target.getUniqueId(), 1, Integer::sum);
                targetId = target.getUniqueId();
            }

            Location head = target.getLocation().clone().add(0.0, 1.8, 0.0);
            Vector direction = head.toVector().subtract(bat.getLocation().toVector());
            double distance = direction.length();
            if (distance <= 1.6) {
                grabbedNow.add(targetId);
                freezeWalk(target);
                playerGrab(target, bat, ctx, now, damage, pulledNow);
                continue;
            }
            grabDir.remove(id);
            Location next = bat.getLocation().add(direction.normalize().multiply(speed));
            next.setYaw(bat.getLocation().getYaw());
            bat.teleport(next);
        }

        // 不再被抓住的人恢复移动
        for (UUID id : new ArrayList<>(grabbedWalkSpeed.keySet())) {
            if (grabbedNow.contains(id)) {
                continue;
            }
            Float original = grabbedWalkSpeed.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player != null && original != null && ctx.arena().isInGame(id)) {
                player.setWalkSpeed(original);
            }
        }
    }

    /** 选一个身上蝙蝠最少的玩家，最多每玩家 max-per-player 只。 */
    private Player pickTarget(DisasterContext ctx, List<Player> alive, Map<UUID, Integer> load) {
        Player best = null;
        int bestLoad = Integer.MAX_VALUE;
        for (Player player : alive) {
            int current = load.getOrDefault(player.getUniqueId(), 0);
            if (current >= maxPerPlayer) {
                continue;
            }
            if (current < bestLoad) {
                bestLoad = current;
                best = player;
            }
        }
        return best;
    }

    private void wander(Bat bat, World world) {
        Location next = bat.getLocation().add(new Vector(
                (Math.random() - 0.5) * speed, (Math.random() - 0.3) * speed * 0.5,
                (Math.random() - 0.5) * speed));
        if (world.getHighestBlockYAt(next) < next.getBlockY()) {
            bat.teleport(next);
        }
    }

    private void freezeWalk(Player player) {
        if (grabbedWalkSpeed.containsKey(player.getUniqueId())) {
            return;
        }
        grabbedWalkSpeed.put(player.getUniqueId(), player.getWalkSpeed());
        player.setWalkSpeed(0.0f);
    }

    private void playerGrab(Player player, Bat bat, DisasterContext ctx, long now,
                            double damage, Set<UUID> pulledNow) {
        // 每个玩家每 tick 只被一只蝙蝠拉动，避免两股力互相拽来拽去
        if (pulledNow.add(player.getUniqueId())) {
            Long lastPull = lastPullMs.get(player.getUniqueId());
            if (lastPull == null || now - lastPull >= 300L) {
                lastPullMs.put(player.getUniqueId(), now);
                Vector fixed = grabDir.get(bat.getUniqueId());
                if (fixed == null) {
                    double angle = ctx.random().nextDouble(Math.PI * 2.0);
                    fixed = new Vector(Math.cos(angle), 0.0, Math.sin(angle));
                    grabDir.put(bat.getUniqueId(), fixed);
                }
                // 直接设置速度（而不是叠加），缓慢拖动
                player.setVelocity(new Vector(
                        fixed.getX() * pullStrength * 3.0, 0.0,
                        fixed.getZ() * pullStrength * 3.0));
            }
        }
        Long last = lastDamageMs.get(player.getUniqueId());
        if (last != null && now - last < damageCooldownMs) {
            return;
        }
        lastDamageMs.put(player.getUniqueId(), now);
        player.damage(ctx.damage(damage), bat);
        ctx.tag(player, 4000L);
    }
}
