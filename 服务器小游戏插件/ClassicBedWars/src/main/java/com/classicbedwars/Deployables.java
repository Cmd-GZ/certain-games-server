package com.classicbedwars;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Egg;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderDragonPart;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LargeFireball;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Silverfish;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerEggThrowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 只跟踪当前房间生成的实体。记录创建时的席位，射手换局不会让旧弹道属于新局。 */
final class Deployables {
    private record Owned(Entity entity, Fighter fighter, int until) {}
    private final Map<UUID, Owned> owned = new HashMap<>();
    private final List<EnderDragon> dragons = new ArrayList<>();
    private final List<Tower> towers = new ArrayList<>();
    private final BedMatch match;
    private final Battlefield field;
    private final World world;

    Deployables(BedMatch match, Battlefield field) {
        this.match = match;
        this.field = field;
        world = match.arena.world();
    }

    private void remember(Entity e, Fighter f, int seconds) {
        e.setPersistent(false);
        owned.put(e.getUniqueId(), new Owned(e, f, match.tick() + seconds * 20));
    }

    void forgetLife(Fighter f) {
        owned.values().removeIf(item -> {
            if (item.fighter() == f && (item.entity() instanceof EnderPearl || item.entity() instanceof Egg)) {
                item.entity().remove();
                return true;
            }
            return false;
        });
    }

    boolean knows(Entity e) {
        return owned.containsKey(e.getUniqueId());
    }

    Fighter owner(Entity e) {
        if (e instanceof Player p) {
            return match.fighter(p);
        }
        Owned source = owned.get(e.getUniqueId());
        if (source != null) {
            return source.fighter();
        }
        return null;
    }

    void use(PlayerInteractEvent event, Fighter f, Material held) {
        Player p = event.getPlayer();
        if (held == Material.FIRE_CHARGE) {
            if (match.tick() < f.nextFireball) {
                return;
            }
            Vector forward = p.getEyeLocation().getDirection().normalize();
            // 旧版 fireball 方向是 0.1 倍的单位向量，再乘原服倍率 10。
            LargeFireball ball = p.launchProjectile(LargeFireball.class, forward);
            ball.setAcceleration(forward.clone().multiply(0.1));
            ball.setVelocity(forward);
            ball.setYield(3);
            ball.setIsIncendiary(false);
            remember(ball, f, 20);
            p.playSound(p.getLocation(), Sound.ENTITY_GHAST_SHOOT, 0.8F, 1);
            f.nextFireball = match.tick() + 10;
        } else {
            if (event.getClickedBlock() == null) {
                return;
            }
            Block b = event.getClickedBlock().getRelative(event.getBlockFace());
            if (!b.isEmpty() || !b.getRelative(BlockFace.UP).isEmpty() || !match.arena.buildable(b)) {
                return;
            }
            guard(b.getLocation().add(0.5, 0, 0.5), f, true);
        }
        ItemStack hand = p.getInventory().getItem(event.getHand());
        p.getInventory().setItem(event.getHand(), hand.getAmount() <= 1 ? ItemStack.empty() : hand.asQuantity(hand.getAmount() - 1));
    }

    void tnt(Block b, Fighter f, Player p) {
        TNTPrimed tnt = world.spawn(b.getLocation().add(0.5, 0, 0.5), TNTPrimed.class, e -> {
            e.setSource(p);
            e.setFuseTicks(45);
            e.setIsIncendiary(false);
        });
        remember(tnt, f, 5);
    }

    boolean explosiveDamage(EntityDamageByEntityEvent e, Fighter source, Fighter victim) {
        Entity entity = e.getDamager();
        if (entity instanceof Fireball) {
            // 火球命中时按原服的范围统一施加伤害，跳过原版的直击和爆炸二次伤害。
            e.setCancelled(true);
            return true;
        }
        if (entity instanceof EnderDragon || entity instanceof EnderDragonPart) {
            return true;
        }
        if (!(entity instanceof TNTPrimed tnt)) {
            return false;
        }
        if (source == null) {
            e.setCancelled(true);
        } else if (source == victim) {
            e.setDamage(1);
            Vector away = e.getEntity().getLocation().subtract(0, 0.5, 0).toVector()
                    .subtract(tnt.getLocation().toVector());
            double distance = away.length();
            if (distance > 1e-6) {
                Vector push = away.normalize().multiply(tnt.getYield() * tnt.getYield() / (5 + distance));
                e.getEntity().setVelocity(push.setY(push.getY() / (distance + 2)));
            }
        } else {
            e.setDamage(source.team == victim.team ? 5 : 10);
        }
        return true;
    }

    private void impact(Location center, Fighter source) {
        for (Player p : world.getNearbyPlayers(center, 3, match::fighting)) {
            Fighter victim = match.fighter(p);
            if (match.tick() < victim.protectedUntil) {
                continue;
            }
            Vector v = p.getLocation().toVector().subtract(center.toVector());
            if (v.lengthSquared() > 1e-6) {
                v.normalize();
            }
            double y = v.getY() < 0 ? v.getY() + 1.5 : v.getY();
            p.setVelocity(v.setY(0.65 * 1.5 * (y <= 0.5 ? 1.0 : y)));
            if (source.team != victim.team) {
                victim.attacker = source.id;
                victim.lastHit = match.tick();
                if (victim.hidden) {
                    field.reveal(p, victim);
                }
            }
            if (source == victim || source.team != victim.team) {
                p.damage(2.0);
            }
        }
    }

    private void explosion(EntityExplodeEvent e) {
        if (!match.running() || !(e.getEntity() instanceof EnderDragon) && !knows(e.getEntity())) {
            e.blockList().clear();
            return;
        }
        e.setYield(0);
        e.blockList().removeIf(b -> !field.built(b) || switch (b.getType()) {
            case GLASS, OBSIDIAN, END_STONE -> true;
            default -> behindGlass(e.getLocation(), b);
        });
        e.blockList().forEach(field::broken);
    }

    private static boolean behindGlass(Location origin, Block target) {
        Vector ray = target.getLocation().add(0.5, 0.5, 0.5).toVector().subtract(origin.toVector());
        int samples = (int) Math.ceil(ray.length() * 5);
        if (samples == 0) {
            return false;
        }
        ray.multiply(1.0 / samples);
        Location test = origin.clone();
        for (int i = 0; i < samples; i++) {
            if (test.add(ray).getBlock().getType() == Material.GLASS) {
                return true;
            }
        }
        return false;
    }

    private void guard(Location point, Fighter f, boolean iron) {
        Mob guard = iron ? world.spawn(point, IronGolem.class) : world.spawn(point, Silverfish.class);
        guard.setRemoveWhenFarAway(false);
        guard.setCanPickupItems(false);
        guard.customName(Chat.color(f.team.side.title() + (iron ? " &f守卫" : " &f蠹虫")));
        guard.setCustomNameVisible(true);
        guard.getAttribute(Attribute.MAX_HEALTH).setBaseValue(iron ? 100 : 8);
        guard.setHealth(iron ? 100 : 8);
        guard.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.25);
        if (!iron) {
            guard.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(4);
        }
        remember(guard, f, iron ? 240 : 15);
        target(guard, f.team);
    }

    private void target(Mob guard, Team allies) {
        Location point = guard.getLocation();
        Player nearest = world.getNearbyPlayers(point, 16,
                p -> match.fighting(p) && match.fighter(p).team != allies && !match.fighter(p).hidden)
                .stream().min(Comparator.comparingDouble(p -> point.distanceSquared(p.getLocation()))).orElse(null);
        if (guard.getTarget() != nearest) {
            guard.setTarget(nearest);
        }
    }

    boolean damageable(EntityDamageEvent e) {
        if (e.getEntity() instanceof EnderDragon || e.getEntity() instanceof EnderDragonPart) {
            return true;
        }
        Fighter own = owner(e.getEntity());
        if (own == null || !(e.getEntity() instanceof Mob)) {
            return false;
        }
        if (e instanceof EntityDamageByEntityEvent hit) {
            Fighter opponent = owner(hit.getDamager());
            return opponent != null && own.team != opponent.team;
        }
        return true;
    }

    void dragons() {
        for (Team team : match.teams) {
            if (match.size(team) > 0) {
                int count = 1 + team.level(Team.Upgrade.DRAGON);
                for (int n = 0; n < count; n++) {
                    // 原 1.8 服也生成原版末影龙，升级增加数量，不会把龙限制为只攻击敌队。
                    EnderDragon dragon = world.spawn(match.arena.waiting().clone().add(0, 10, 0), EnderDragon.class);
                    dragon.setPersistent(false);
                    // 在主世界用 API 生成的现代龙默认悬停，需显式进入巡航才会寻找目标。
                    dragon.setPhase(EnderDragon.Phase.CIRCLING);
                    dragons.add(dragon);
                }
            }
        }
    }

    void handle(Event event) {
        switch (event) {
            case EntityExplodeEvent e -> explosion(e);
            case EntityTargetLivingEntityEvent e -> {
                Fighter f = owner(e.getEntity());
                if (f != null && e.getTarget() != null && (!(e.getTarget() instanceof Player p)
                        || !match.fighting(p) || match.fighter(p).team == f.team)) {
                    e.setCancelled(true);
                }
            }
            case EntityDeathEvent e -> {
                if (knows(e.getEntity()) || dragons.contains(e.getEntity())) {
                    e.getDrops().clear();
                    e.setDroppedExp(0);
                }
            }
            case PlayerEggThrowEvent e -> e.setHatching(false);
            case ProjectileLaunchEvent e -> {
                Projectile projectile = e.getEntity();
                if (projectile.getShooter() instanceof Player p) {
                    if (!match.fighting(p)) {
                        e.setCancelled(true);
                    } else {
                        remember(projectile, match.fighter(p), 60);
                        if (projectile instanceof AbstractArrow arrow) {
                            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                        }
                    }
                }
            }
            case ProjectileHitEvent e -> {
                Projectile projectile = e.getEntity();
                Fighter f = owner(projectile);
                if (f != null && match.running() && projectile.getWorld() == world) {
                    if (projectile instanceof Fireball) {
                        impact(projectile.getLocation(), f);
                    } else if (projectile instanceof Snowball) {
                        guard(projectile.getLocation(), f, false);
                    }
                }
            }
            default -> { }
        }
    }

    private void bridge(Egg egg, Fighter f) {
        Player p = Bukkit.getPlayer(f.id);
        Location point = egg.getLocation();
        if (p == null || !match.fighting(p) || point.getWorld() != world
                || point.distanceSquared(p.getLocation()) > 27 * 27 || p.getY() - point.getY() > 9) {
            egg.remove();
            return;
        }
        if (point.distanceSquared(p.getLocation()) <= 16) {
            return;
        }
        Block b = point.subtract(0, 2, 0).getBlock();
        field.build(b, f.team.side.wool);
        field.build(b.getRelative(-1, 0, 0), f.team.side.wool);
        field.build(b.getRelative(0, 0, -1), f.team.side.wool);
    }

    void tower(Block anchor, BlockFace facing, Fighter f) {
        towers.add(new Tower(anchor, facing, f.team.side.wool));
    }

    void tick() {
        for (Iterator<Owned> it = owned.values().iterator(); it.hasNext();) {
            Owned item = it.next();
            Entity entity = item.entity();
            if (!entity.isValid() || match.tick() >= item.until() || entity.getWorld() != world
                    || Math.abs(entity.getX()) > 151 || Math.abs(entity.getZ()) > 151 || entity.getY() < -4) {
                entity.remove();
                it.remove();
            } else if (entity instanceof Mob guard && match.tick() % 10 == 0) {
                target(guard, item.fighter().team);
            } else if (entity instanceof Egg egg) {
                bridge(egg, item.fighter());
            }
        }
        towers.removeIf(tower -> tower.step(field));
    }

    void close() {
        owned.values().forEach(item -> item.entity().remove());
        owned.clear();
        dragons.forEach(Entity::remove);
        dragons.clear();
        towers.clear();
    }

    /** 速建塔按摆放方向旋转。门洞占三格，塔心留出梯井，每 tick 建两格。 */
    private static final class Tower {
        private record Cell(int x, int y, int z, boolean ladder) {}
        private static final List<Cell> SHAPE = shape();
        private final Block origin;
        private final BlockFace facing;
        private final Material wool;
        private int cursor;

        Tower(Block origin, BlockFace facing, Material wool) {
            this.origin = origin;
            this.facing = facing;
            this.wool = wool;
        }

        private static List<Cell> shape() {
            List<Cell> cells = new ArrayList<>();
            for (int y = 0; y <= 5; y++) {
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 1; z++) {
                        boolean side = Math.abs(x) == 2;
                        boolean edge = z == -2 || z == 1;
                        boolean entry = x == 0 && z == -2 && y < 3;
                        if (!entry && (y == 5 || side != edge) && !(x == 0 && z == 0)) {
                            cells.add(new Cell(x, y, z, false));
                        }
                    }
                }
                cells.add(new Cell(0, y, 0, true));
            }
            for (int y = 5; y <= 7; y++) {
                for (int direction : List.of(-1, 1)) {
                    for (int z = -2; z <= 1; z++) {
                        if (y == 6 || z == -2 || z == 1) {
                            cells.add(new Cell(3 * direction, y, z, false));
                        }
                    }
                    for (int x = -2; x <= 2; x++) {
                        if (y == 6 || x % 2 == 0) {
                            cells.add(new Cell(x, y, direction < 0 ? -3 : 2, false));
                        }
                    }
                }
            }
            return List.copyOf(cells);
        }

        boolean step(Battlefield field) {
            int dx = facing.getModX(), dz = facing.getModZ();
            for (int i = 0; i < 2 && cursor < SHAPE.size(); i++) {
                Cell c = SHAPE.get(cursor++);
                Block b = origin.getRelative(c.x() * dz + c.z() * dx, c.y(), c.z() * dz - c.x() * dx);
                if (field.build(b, c.ladder() ? Material.LADDER : wool)) {
                    if (c.ladder()) {
                        Ladder ladder = (Ladder) b.getBlockData();
                        ladder.setFacing(facing.getOppositeFace());
                        b.setBlockData(ladder, false);
                    }
                    if (i == 0) {
                        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_WOOL_PLACE, 0.8F, 0.5F);
                    }
                }
            }
            return cursor >= SHAPE.size();
        }
    }
}
