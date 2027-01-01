package com.disaster.disaster;

import com.disaster.DisasterArena;
import com.disaster.DisasterPlugin;
import com.hub.util.Chat;
import com.hub.diagnostics.Failures;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * 一次灾难激活的运行上下文：限制预算、登记实体与效果、结束时统一收尾。
 */
public final class DisasterContext {

    public interface MoveHook {
        void onMove(PlayerMoveEvent event);
    }

    public interface JumpHook {
        void onJump(Player player);
    }

    public interface SneakHook {
        void onSneak(Player player, boolean sneaking);
    }

    private final DisasterPlugin plugin;
    private final DisasterArena arena;
    private final String disasterId;
    private final Random random = new Random();

    private final Set<BukkitTask> tasks = new LinkedHashSet<>();
    private boolean closed;
    private boolean failed;

    private final List<Wave> waves = new ArrayList<>();
    private boolean spreading;
    private final Set<UUID> spawned = new LinkedHashSet<>();
    private long lastSpawnPruneMs;
    private final Map<UUID, List<PotionEffectType>> effects = new HashMap<>();
    private final Set<UUID> noGravity = new LinkedHashSet<>();
    private final Set<UUID> weatherPlayers = new LinkedHashSet<>();
    private final Map<UUID, Boolean> originalFlight = new HashMap<>();

    public DisasterContext(DisasterPlugin plugin, DisasterArena arena, String disasterId) {
        this.plugin = plugin;
        this.arena = arena;
        this.disasterId = disasterId;
    }

    boolean failed() {
        return failed;
    }

    /** 同时登记到灾难和房间，提前结束任意一层都会取消尚未执行的回调。 */
    public BukkitTask repeat(Runnable action, long delay, long period) {
        BukkitTask task = arena.track(Bukkit.getScheduler().runTaskTimer(plugin,
                () -> run(action), delay, period));
        tasks.add(task);
        return task;
    }

    private void run(Runnable action) {
        if (!closed && !failed && arena.isLive()) {
            try {
                action.run();
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("Disaster.task/" + disasterId, ex);
                // 下一个调度周期经 stop 和 cleanup 成对回收，不能继续 pulse 已损坏的灾难。
                failed = true;
            }
        }
    }

    public DisasterPlugin plugin() {
        return plugin;
    }

    public DisasterArena arena() {
        return arena;
    }

    public String id() {
        return disasterId;
    }

    public Random random() {
        return random;
    }

    // ---------- 玩家与位置 ----------

    public List<Player> alive() {
        return arena.alivePlayers();
    }

    public Player randomAlive() {
        List<Player> alive = alive();
        return alive.isEmpty() ? null : alive.get(random.nextInt(alive.size()));
    }

    public boolean inside(Location loc) {
        return arena.isInside(loc);
    }

    /** 场地内随机地面点（向下找第一个非空气方块）；找不到时退回最低层上方。 */
    public Location randomGround(double margin) {
        World world = arena.getWorld();
        if (world == null) {
            return null;
        }
        int minX = arena.getMinX() + (int) Math.ceil(margin);
        int maxX = arena.getMaxX() - (int) Math.ceil(margin);
        int minZ = arena.getMinZ() + (int) Math.ceil(margin);
        int maxZ = arena.getMaxZ() - (int) Math.ceil(margin);
        if (minX > maxX || minZ > maxZ) {
            minX = arena.getMinX();
            maxX = arena.getMaxX();
            minZ = arena.getMinZ();
            maxZ = arena.getMaxZ();
        }
        int x = minX + random.nextInt(maxX - minX + 1);
        int z = minZ + random.nextInt(maxZ - minZ + 1);
        for (int y = arena.getMaxY() - 1; y >= arena.getMinY(); y--) {
            if (!world.getBlockAt(x, y, z).getType().isAir()) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
        }
        return new Location(world, x + 0.5, arena.getMinY() + 1.0, z + 0.5);
    }

    /** 场地内随机点，指定高度（用于从天上往下扔东西）。 */
    public Location randomAt(double y) {
        World world = arena.getWorld();
        if (world == null) {
            return null;
        }
        int x = arena.getMinX() + random.nextInt(Math.max(1, arena.getMaxX() - arena.getMinX() + 1));
        int z = arena.getMinZ() + random.nextInt(Math.max(1, arena.getMaxZ() - arena.getMinZ() + 1));
        return new Location(world, x + 0.5, y, z + 0.5);
    }

    private Integer cachedTopY;

    /** 场地最高方块 + extra 的落点高度；只在一次灾难激活内扫描一次。 */
    public int skyY(int extra) {
        if (cachedTopY == null) {
            cachedTopY = arena.highestBlockY();
        }
        World world = arena.getWorld();
        int max = world == null ? 320 : world.getMaxHeight() - 2;
        return Math.min(max, cachedTopY + extra);
    }

    /** 场地内随机 x/z、从最高方块上方 extra 格生成（永远在建筑外部）。 */
    public Location skySpawn(int extra) {
        World world = arena.getWorld();
        if (world == null) {
            return null;
        }
        int minX = arena.getMinX() + 2;
        int maxX = arena.getMaxX() - 2;
        int minZ = arena.getMinZ() + 2;
        int maxZ = arena.getMaxZ() - 2;
        if (minX > maxX || minZ > maxZ) {
            minX = arena.getMinX();
            maxX = arena.getMaxX();
            minZ = arena.getMinZ();
            maxZ = arena.getMaxZ();
        }
        int x = minX + random.nextInt(Math.max(1, maxX - minX + 1));
        int z = minZ + random.nextInt(Math.max(1, maxZ - minZ + 1));
        return new Location(world, x + 0.5, skyY(extra), z + 0.5);
    }

    /**
     * 在玩家附近的「视野盲区」找一个地面刷新点：背后、被方块挡住、或者上下楼（高度差 ≥3）。
     * 找不到时返回 null，调用方可以退回随机地面。
     */
    public Location blindSpawn(Player player, double minDistance, double maxDistance) {
        if (player == null) {
            return null;
        }
        World world = arena.getWorld();
        if (world == null) {
            return null;
        }
        Location origin = player.getLocation();
        Vector facing = origin.getDirection();
        int minX = arena.getMinX() + 2;
        int maxX = arena.getMaxX() - 2;
        int minZ = arena.getMinZ() + 2;
        int maxZ = arena.getMaxZ() - 2;
        if (minX > maxX || minZ > maxZ) {
            return null;
        }
        for (int attempt = 0; attempt < 32; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double dist = minDistance
                    + random.nextDouble(Math.max(0.1, maxDistance - minDistance));
            int x = (int) Math.floor(origin.getX() + Math.cos(angle) * dist);
            int z = (int) Math.floor(origin.getZ() + Math.sin(angle) * dist);
            if (x < minX || x > maxX || z < minZ || z > maxZ) {
                continue;
            }
            int startY = Math.min((int) origin.getY() + 8, arena.getMaxY());
            int groundY = -1;
            for (int y = startY; y >= arena.getMinY(); y--) {
                if (!world.getBlockAt(x, y, z).getType().isAir()) {
                    groundY = y;
                    break;
                }
            }
            if (groundY < 0) {
                continue;
            }
            Location spawn = new Location(world, x + 0.5, groundY + 1.0, z + 0.5);
            if (!arena.isInside(spawn, 0)) {
                continue;
            }
            double dx = spawn.getX() - origin.getX();
            double dz = spawn.getZ() - origin.getZ();
            boolean behind = dx * facing.getX() + dz * facing.getZ() < 0;
            boolean blocked = !player.hasLineOfSight(spawn);
            boolean differentLevel = Math.abs(spawn.getY() - origin.getY()) >= 3.0;
            if (behind || blocked || differentLevel) {
                return spawn;
            }
        }
        return null;
    }

    // ---------- 预算 ----------

    public int blocksPerPulse() {
        return arena.getSettings().getBlocksPerPulse();
    }

    /** 该灾难在 disasters.yml 里的自定义整数参数。 */
    public int extraInt(String key, int fallback) {
        return arena.getSettings().getExtraInt(disasterId, key, fallback);
    }

    public double extraDouble(String key, double fallback) {
        return arena.getSettings().getExtraDouble(disasterId, key, fallback);
    }

    /** 按 config 的 disasters.<id>.multiplier 缩放数量（默认 1.0）。 */
    public int scaled(int base) {
        return Math.max(0, (int) Math.round(base * arena.getSettings().getMultiplier(disasterId)));
    }

    public int scaled(double base) {
        return Math.max(0, (int) Math.round(base * arena.getSettings().getMultiplier(disasterId)));
    }

    /** 按 config 的 disasters.<id>.damage-multiplier 缩放伤害（默认 1.0）。 */
    public double damage(double base) {
        return Math.max(0.0, base * arena.getSettings().getDamageMultiplier(disasterId));
    }

    /** 按 config 的 disasters.<id>.power-multiplier 缩放爆炸威力（默认 1.0）。 */
    public float power(float base) {
        return (float) Math.max(0.0, base * arena.getSettings().getPowerMultiplier(disasterId));
    }

    /**
     * 每秒一波，仍按轮次把余数分给前几批。常驻的箭雨等只登记一个定时器，
     * 避免每秒把 20 个已经执行完的延迟任务留在会话里，直到整场结束。
     */
    public void stagger(int total, int batches, IntConsumer consumer) {
        if (total <= 0 || closed) return;
        waves.add(new Wave(total, Math.clamp(batches, 1, Math.min(20, total)), consumer));
        if (!spreading) {
            spreading = true;
            repeat(() -> waves.removeIf(Wave::tick), 1L, 1L);
        }
    }

    private static final class Wave {
        private final int count;
        private final int per;
        private final int remainder;
        private final IntConsumer consumer;
        private int batch;
        private int tick;

        Wave(int total, int count, IntConsumer consumer) {
            this.count = count;
            this.per = total / count;
            this.remainder = total % count;
            this.consumer = consumer;
        }

        boolean tick() {
            if (tick++ >= Math.round(batch * 20.0 / count)) {
                consumer.accept(per + (batch < remainder ? 1 : 0));
                batch++;
            }
            return batch == count;
        }
    }

    public int entityCap() {
        return arena.getSettings().getEntitiesPerDisaster();
    }

    public int spawnedCount() {
        // 常驻灾难会一直刷新；每秒清一次已经消失的实体，否则数量永远卡在上限
        long now = System.currentTimeMillis();
        if (now - lastSpawnPruneMs >= 1000L) {
            lastSpawnPruneMs = now;
            spawned.removeIf(id -> {
                Entity entity = Bukkit.getEntity(id);
                boolean gone = entity == null || !entity.isValid();
                if (gone) {
                    arena.untrackEntity(id);
                }
                return gone;
            });
        }
        return spawned.size();
    }

    // ---------- 登记与效果 ----------

    public <T extends Entity> T track(T entity) {
        if (entity != null) {
            spawned.add(entity.getUniqueId());
            arena.trackEntity(entity.getUniqueId(), disasterId);
            com.disaster.util.EntityTag.tag(entity, com.disaster.util.EntityTag.ARENA, arena.getRoomId());
            com.disaster.util.EntityTag.tag(entity, com.disaster.util.EntityTag.DISASTER, disasterId);
        }
        return entity;
    }

    public void untrack(UUID id) {
        spawned.remove(id);
        arena.untrackEntity(id);
    }

    public void tag(Player player, long ttlMs) {
        if (player != null) {
            arena.tagPlayer(player.getUniqueId(), disasterId, ttlMs);
        }
    }

    public void effect(Player player, PotionEffectType type, int seconds, int amplifier) {
        if (player == null) {
            return;
        }
        player.addPotionEffect(new org.bukkit.potion.PotionEffect(type, Math.max(20, seconds * 20), amplifier));
        effects.computeIfAbsent(player.getUniqueId(), k -> new ArrayList<>()).add(type);
    }

    public void noGravity(Player player, boolean value) {
        if (player == null) {
            return;
        }
        player.setGravity(!value);
        if (value) {
            noGravity.add(player.getUniqueId());
        } else {
            noGravity.remove(player.getUniqueId());
        }
    }

    /** 只改这名玩家自己的天气，不影响同一世界里的其它房间。 */
    public void weather(Player player, org.bukkit.WeatherType type) {
        if (player == null) {
            return;
        }
        player.setPlayerWeather(type);
        weatherPlayers.add(player.getUniqueId());
    }

    /**
     * 临时放开飞行权限。原版会在玩家连续离地约 4 秒时踢人（"Flying is not enabled"），
     * 零重力/龙卷风这种长时间滞空的灾难必须放开一下。
     */
    public void allowFlight(Player player, boolean allow) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        if (allow) {
            originalFlight.putIfAbsent(id, player.getAllowFlight());
            player.setAllowFlight(true);
        } else {
            Boolean original = originalFlight.remove(id);
            player.setAllowFlight(original != null && original);
            if (!player.getAllowFlight()) {
                player.setFlying(false);
            }
        }
    }

    public void setMoveHook(MoveHook hook) {
        arena.setMoveHook(this, hook);
    }

    public void setJumpHook(JumpHook hook) {
        arena.setJumpHook(this, hook);
    }

    /** 禁止跳跃开关（结束/清理时由 clearHooks 兜底复位）。 */
    public void setNoJump(boolean value) {
        arena.setNoJump(this, value);
    }

    public void setSneakHook(SneakHook hook) {
        arena.setSneakHook(this, hook);
    }

    public void broadcast(String message) {
        arena.broadcast(message);
    }

    /** 降临时的开场播报：disasters.yml 的 broadcasts.<id> 可覆盖，缺省用传入的原文。 */
    public void announce(String fallback) {
        arena.broadcast(arena.getSettings().getBroadcast(disasterId, fallback));
    }

    public void actionBarAll(String message) {
        for (Player p : alive()) {
            Chat.actionBar(p, message);
        }
    }

    // ---------- 收尾 ----------

    public void cleanup() {
        if (closed) return;
        closed = true;
        for (BukkitTask task : tasks) task.cancel();
        tasks.clear();
        waves.clear();
        for (UUID id : new ArrayList<>(spawned)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null && !(entity instanceof Player)) {
                entity.remove();
            }
            arena.untrackEntity(id);
        }
        spawned.clear();

        for (Map.Entry<UUID, List<PotionEffectType>> entry : effects.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && arena.isInGame(player.getUniqueId())) {
                for (PotionEffectType type : entry.getValue()) {
                    player.removePotionEffect(type);
                }
            }
        }
        effects.clear();

        for (UUID id : noGravity) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && arena.isInGame(player.getUniqueId())) {
                player.setGravity(true);
            }
        }
        noGravity.clear();

        for (UUID id : weatherPlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && arena.isInGame(player.getUniqueId())) {
                player.resetPlayerWeather();
            }
        }
        weatherPlayers.clear();

        for (Map.Entry<UUID, Boolean> entry : originalFlight.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && arena.isInGame(player.getUniqueId())) {
                player.setAllowFlight(entry.getValue());
                if (!player.getAllowFlight()) {
                    player.setFlying(false);
                }
            }
        }
        originalFlight.clear();

        arena.clearHooks(this);
    }
}
