package com.lobbytoys;

import com.hub.api.HubAPI;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 主城「坐到别人头顶」：空手右键另一个玩家骑上去，被骑的人 Shift 放人下来、空手右键把整串人甩飞。
 * <p>
 * 座位是挂在被坐玩家身上的隐形小盔甲架（原版乘客链：被坐玩家 → 座位 → 乘客），
 * 位置由原版 rideTick 同步，不用逐刻传送，跳跃不抖；座位高度 = 被坐玩家身高 + `head-sit.height`。
 * <p>
 * 空手右键空气时客户端不发 use 包，所以给被坐玩家在准星前方挂一个隐形 Interaction 实体兜底：
 * 只在「头顶有人 + 主手为空 + 准星前方没有方块/实体」时出现，右键命中它就等于右键空气。
 * <p>
 * 只允许「玩家坐玩家」，NPC/分身/其他实体都不行。进入非主城世界或大多数小游戏（骗子酒馆除外）时自动下来。
 */
public final class HeadSitManager {

    private static final String SEAT_TAG = "lobbytoys-headseat";
    private static final String BUBBLE_TAG = "lobbytoys-headaim";
    /** 小盔甲架（setSmall）的基础高度；用它乘 SCALE 得到想要的座位高度。 */
    private static final float SMALL_STAND_HEIGHT = 0.9875f;
    /** 兜底 Interaction 的边长与离眼睛的距离。 */
    private static final float BUBBLE_SIZE = 0.6f;
    private static final double BUBBLE_DISTANCE = 2.0;
    private static final double AIM_RANGE = 5.0;
    /**
     * 乘客所在的「不碰撞」计分板队伍。玩家之间的挤压是客户端按队伍 COLLISION_RULE 判定的，
     * setCollidable 管不到；把乘客放进 NEVER 队伍后，客户端就不会再和任何人互相挤。
     */
    private static final String NO_COLLIDE_TEAM = "lobbytoys_head";

    private static final class Seat {
        final ArmorStand stand;
        final UUID mountId;
        /** 坐上之前的可碰撞状态，下来时还原。 */
        final boolean wasCollidable;

        Seat(ArmorStand stand, UUID mountId, boolean wasCollidable) {
            this.stand = stand;
            this.mountId = mountId;
            this.wasCollidable = wasCollidable;
        }
    }

    private final LobbyToysPlugin plugin;
    /** 坐着的人 → 他的座位。 */
    private final Map<UUID, Seat> seatsByRider = new HashMap<>();
    /** 被坐的人 → 直接坐在他头顶的那个人。 */
    private final Map<UUID, UUID> riderByMount = new HashMap<>();
    /** 被坐的人 → 准星前的隐形可点击实体（空手右键空气兜底）。 */
    private final Map<UUID, Interaction> bubbles = new HashMap<>();
    private final Set<UUID> bubbleIds = new HashSet<>();
    private int taskId = -1;

    public HeadSitManager(LobbyToysPlugin plugin) {
        this.plugin = plugin;
        cleanupLeftovers();
    }

    public void start() {
        taskId = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L).getTaskId();
    }

    public void stop() {
        if (taskId != -1) {
            Bukkit.getScheduler().cancelTask(taskId);
            taskId = -1;
        }
        for (UUID riderId : new ArrayList<>(seatsByRider.keySet())) {
            dismissRider(riderId);
        }
        for (UUID mountId : new ArrayList<>(bubbles.keySet())) {
            removeBubble(mountId);
        }
        seatsByRider.clear();
        riderByMount.clear();
        bubbles.clear();
        bubbleIds.clear();
        cleanupLeftovers();
    }

    // ---------- 查询 ----------

    /** 玩家正骑在谁头上；没骑在玩家头上返回 null（坐在椅子/其他载具上也算 null）。 */
    public Player mountOf(Player player) {
        return validMount(player);
    }

    private Player validMount(Player player) {
        Seat seat = seatsByRider.get(player.getUniqueId());
        if (seat == null) {
            return null;
        }
        if (!seat.stand.isValid() || player.getVehicle() != seat.stand) {
            dismissRider(player.getUniqueId());
            return null;
        }
        Player mount = Bukkit.getPlayer(seat.mountId);
        if (mount == null || !mount.isOnline()) {
            dismissRider(player.getUniqueId());
            return null;
        }
        return mount;
    }

    /** 谁正坐在这个玩家头顶；没有返回 null。 */
    public Player directRiderOf(Player player) {
        UUID riderId = riderByMount.get(player.getUniqueId());
        if (riderId == null) {
            return null;
        }
        Player rider = Bukkit.getPlayer(riderId);
        Seat seat = seatsByRider.get(riderId);
        if (rider == null || seat == null || !seat.stand.isValid() || rider.getVehicle() != seat.stand) {
            riderByMount.remove(player.getUniqueId());
            dismissRider(riderId);
            return null;
        }
        return rider;
    }

    /** 这个玩家头顶上的一串人，从最下面那个人开始往上排。 */
    private List<Player> stackAbove(Player base) {
        List<Player> out = new ArrayList<>();
        Player current = base;
        while (out.size() < 32) {
            Player next = directRiderOf(current);
            if (next == null || out.contains(next)) {
                break;
            }
            out.add(next);
            current = next;
        }
        return out;
    }

    /** 这个玩家当前能不能参与头顶玩法（主城 + 不在会清场的游戏里）。 */
    public boolean canUse(Player player) {
        if (!plugin.settings().headSitEnabled || player == null || !player.isOnline()) {
            return false;
        }
        if (!plugin.settings().isAllowedWorld(player.getWorld())) {
            return false;
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        String game = HubAPI.gameOf(player.getUniqueId());
        return game == null || plugin.settings().headSitKeepGames.contains(game);
    }

    // ---------- 坐上去 / 下来 ----------

    /** 右键玩家时调用：坐上对方头顶。返回 false 表示这次不该拦右键。 */
    public boolean sit(Player rider, Player mount) {
        if (rider == null || mount == null || rider.equals(mount)) {
            return false;
        }
        if (!canUse(rider) || !canUse(mount)) {
            return false;
        }
        if (rider.getWorld() != mount.getWorld()) {
            return false;
        }
        double max = plugin.settings().headSitMaxDistance;
        if (rider.getLocation().distanceSquared(mount.getLocation()) > max * max) {
            return false;
        }
        if (rider.isInsideVehicle() || rider.isSneaking()) {
            return false;
        }
        if (directRiderOf(mount) != null) {
            return false;
        }
        if (isInStack(mount, rider)) {
            return false;
        }
        ArmorStand stand = spawnSeat(mount);
        if (stand == null) {
            return false;
        }
        // 原版乘客链：被坐玩家 → 座位 → 乘客，位置由 rideTick 同步，不用逐刻传送
        if (!mount.addPassenger(stand)) {
            stand.remove();
            return false;
        }
        if (!stand.addPassenger(rider)) {
            mount.removePassenger(stand);
            stand.remove();
            return false;
        }
        boolean wasCollidable = rider.isCollidable();
        rider.setCollidable(false);
        applyNoCollision(rider);
        seatsByRider.put(rider.getUniqueId(), new Seat(stand, mount.getUniqueId(), wasCollidable));
        riderByMount.put(mount.getUniqueId(), rider.getUniqueId());
        if (!plugin.settings().headSitMessageSit.isEmpty()) {
            Chat.actionBar(rider, plugin.settings().headSitMessageSit.replace("%mount%", mount.getName()));
        }
        if (!plugin.settings().headSitMessageSat.isEmpty()) {
            Chat.actionBar(mount, plugin.settings().headSitMessageSat.replace("%rider%", rider.getName()));
        }
        return true;
    }

    /** 隐形小盔甲架座位；用 SCALE 把高度调成 head-sit.height。 */
    private ArmorStand spawnSeat(Player mount) {
        float seatHeight = (float) Math.max(0.05, plugin.settings().headSitHeight);
        return mount.getWorld().spawn(mount.getLocation(), ArmorStand.class, as -> {
            as.setInvisible(true);
            as.setSmall(true);
            as.setMarker(false);
            as.setGravity(false);
            as.setBasePlate(false);
            as.setArms(false);
            as.setSilent(true);
            as.setInvulnerable(true);
            as.setPersistent(false);
            as.setCanPickupItems(false);
            as.setCollidable(false);
            as.addScoreboardTag(SEAT_TAG);
            AttributeInstance scale = as.getAttribute(Attribute.SCALE);
            if (scale != null) {
                scale.setBaseValue(seatHeight / SMALL_STAND_HEIGHT);
            }
        });
    }

    /**
     * 从 base 开始往上找，如果 candidate 已经在里面，说明再坐上去会成环。
     * （A 骑 B 时 B 不能再骑 A。）
     */
    private boolean isInStack(Player base, Player candidate) {
        Player current = base;
        for (int depth = 0; depth < 32 && current != null; depth++) {
            if (current.equals(candidate)) {
                return true;
            }
            current = mountOf(current);
        }
        return false;
    }

    /** 把坐在 base 头顶上的一串人全部叫下来（不飞出去）。 */
    public void dropAbove(Player base) {
        if (base == null) {
            return;
        }
        UUID riderId = riderByMount.get(base.getUniqueId());
        if (riderId != null) {
            dismissRider(riderId);
        }
    }

    /** 让 rider 自己（以及它头顶上的一串人）从载具上下来。 */
    public void dropSelf(Player rider) {
        if (rider == null) {
            return;
        }
        dismissRider(rider.getUniqueId());
    }

    /** 让 rider 以及叠在他头顶上的人全部下车；座位实体一并清掉。 */
    private void dismissRider(UUID riderId) {
        Seat seat = seatsByRider.remove(riderId);
        UUID above = riderByMount.remove(riderId);
        if (above != null) {
            dismissRider(above);
        }
        if (seat == null) {
            return;
        }
        riderByMount.remove(seat.mountId);
        if (!riderByMount.containsKey(seat.mountId)) {
            removeBubble(seat.mountId);
        }
        Player rider = Bukkit.getPlayer(riderId);
        if (rider != null) {
            if (rider.getVehicle() == seat.stand) {
                rider.leaveVehicle();
            }
            clearNoCollision(rider);
            rider.setCollidable(seat.wasCollidable);
        }
        if (seat.stand.isValid()) {
            seat.stand.remove();
        }
    }

    /** 被骑的人右键：把头顶上的一串人一起甩出去。 */
    public boolean throwAbove(Player mount) {
        List<Player> chain = stackAbove(mount);
        if (chain.isEmpty()) {
            return false;
        }
        Location origin = mount.getLocation();
        Vector direction = origin.getDirection();
        direction.setY(0);
        if (direction.lengthSquared() < 1e-6) {
            direction = new Vector(0, 0, 1);
        }
        direction.normalize();
        double power = plugin.settings().headSitThrowPower;
        double up = plugin.settings().headSitThrowUp;

        UUID direct = riderByMount.get(mount.getUniqueId());
        if (direct != null) {
            dismissRider(direct);
        }
        for (Player player : chain) {
            player.setFallDistance(0f);
            player.setVelocity(direction.clone().multiply(power).add(new Vector(0, up, 0)));
            if (!plugin.settings().headSitMessageThrown.isEmpty()) {
                Chat.actionBar(player, plugin.settings().headSitMessageThrown);
            }
        }
        mount.getWorld().playSound(origin, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.0f, 0.9f);
        return true;
    }

    // ---------- 右键甩飞 ----------

    /** 右键时调用：如果头顶有人就整串甩出去。返回 true 表示这次右键已被甩飞吃掉。 */
    public boolean throwIfCarrying(Player player) {
        if (!plugin.settings().headSitEnabled || !canUse(player)) {
            return false;
        }
        if (directRiderOf(player) == null) {
            return false;
        }
        return throwAbove(player);
    }

    /** other 是不是正叠在 base 头顶上的人（右键头上的人也能直接甩飞）。 */
    public boolean isAbove(Player base, Player other) {
        return stackAbove(base).contains(other);
    }

    /** 这个实体是不是本插件给「空手右键空气」准备的兜底点击体。 */
    public boolean isBubble(Entity entity) {
        return entity != null && bubbleIds.contains(entity.getUniqueId());
    }

    /** 新玩家上线时把现有的兜底点击体对他隐藏。 */
    public void hideBubblesFrom(Player player) {
        for (Interaction bubble : bubbles.values()) {
            if (bubble.isValid()) {
                player.hideEntity(plugin, bubble);
            }
        }
    }

    // ---------- 每刻维护 ----------

    private void tick() {
        if (!plugin.settings().headSitEnabled) {
            return;
        }
        Set<UUID> handledMounts = new HashSet<>();
        for (UUID riderId : new ArrayList<>(seatsByRider.keySet())) {
            Player rider = Bukkit.getPlayer(riderId);
            if (rider == null || !rider.isOnline()) {
                dismissRider(riderId);
                continue;
            }
            Player mount = validMount(rider);
            if (mount == null) {
                continue;
            }
            if (!canUse(rider) || !canUse(mount)) {
                dismissRider(riderId);
                continue;
            }
            Seat seat = seatsByRider.get(riderId);
            if (seat == null) {
                continue;
            }
            if (rider.isCollidable()) {
                rider.setCollidable(false);
            }
            syncSeatRotation(seat.stand, mount);
            if (handledMounts.add(mount.getUniqueId())) {
                updateBubble(mount);
            }
        }
    }

    /** 座位朝向跟随被坐玩家（位置本身由原版乘客链同步）。 */
    private void syncSeatRotation(ArmorStand stand, Player mount) {
        float yaw = mount.getLocation().getYaw();
        if (Math.abs(stand.getLocation().getYaw() - yaw) > 1.0f) {
            stand.setRotation(yaw, 0f);
        }
    }

    /**
     * 空手右键空气在客户端不会发包（SPIGOT-604），所以头顶有人时在准星前方挂一个隐形
     * Interaction 实体：右键命中它同样会触发 PlayerInteractEntityEvent，我们借此甩飞。
     * 只在这个人头顶有人、主手为空、且准星前方没有方块/实体时启用。
     */
    private void updateBubble(Player mount) {
        boolean need = plugin.settings().headSitEnabled && mount.isOnline()
                && directRiderOf(mount) != null
                && mount.getInventory().getItemInMainHand().getType().isAir()
                && !aimingAtSomething(mount);
        Interaction bubble = bubbles.get(mount.getUniqueId());
        if (!need) {
            if (bubble != null && bubble.isValid()) {
                if (bubble.getInteractionWidth() > 0.01f) {
                    bubble.setInteractionWidth(0.001f);
                    bubble.setInteractionHeight(0.001f);
                }
            }
            return;
        }
        Location eye = mount.getEyeLocation();
        Vector direction = eye.getDirection();
        Location target = eye.clone().add(direction.clone().multiply(BUBBLE_DISTANCE));
        target.subtract(0, BUBBLE_SIZE / 2.0, 0);
        if (bubble == null || !bubble.isValid()) {
            if (bubble != null) {
                bubbleIds.remove(bubble.getUniqueId());
            }
            bubble = mount.getWorld().spawn(target, Interaction.class, i -> {
                i.setInteractionWidth(BUBBLE_SIZE);
                i.setInteractionHeight(BUBBLE_SIZE);
                i.setResponsive(true);
                i.setPersistent(false);
                i.addScoreboardTag(BUBBLE_TAG);
            });
            bubbles.put(mount.getUniqueId(), bubble);
            bubbleIds.add(bubble.getUniqueId());
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.equals(mount)) {
                    other.hideEntity(plugin, bubble);
                }
            }
            return;
        }
        if (bubble.getInteractionWidth() < 0.01f) {
            bubble.setInteractionWidth(BUBBLE_SIZE);
            bubble.setInteractionHeight(BUBBLE_SIZE);
        }
        Location current = bubble.getLocation();
        if (current.getWorld() != target.getWorld() || current.distanceSquared(target) > 1e-4) {
            bubble.teleport(target);
        }
    }

    /** 准星前方是否已经有方块或别的实体（有的话就不需要兜底，正常右键就行）。 */
    private boolean aimingAtSomething(Player mount) {
        Location eye = mount.getEyeLocation();
        Vector direction = eye.getDirection();
        RayTraceResult block = mount.getWorld()
                .rayTraceBlocks(eye, direction, AIM_RANGE, FluidCollisionMode.NEVER, true);
        if (block != null && block.getHitBlock() != null) {
            return true;
        }
        RayTraceResult entity = mount.getWorld()
                .rayTraceEntities(eye, direction, AIM_RANGE, 0.3, e -> isAimTarget(mount, e));
        return entity != null && entity.getHitEntity() != null;
    }

    private boolean isAimTarget(Player mount, Entity entity) {
        if (entity == null || entity.equals(mount) || isBubble(entity)) {
            return false;
        }
        if (entity instanceof Player player && isAbove(mount, player)) {
            return false;
        }
        // 座位盔甲架是我们自己放的无形实体，不算挡路
        if (entity instanceof ArmorStand) {
            for (Seat seat : seatsByRider.values()) {
                if (seat.stand.getUniqueId().equals(entity.getUniqueId())) {
                    return false;
                }
            }
        }
        return true;
    }

    private void removeBubble(UUID mountId) {
        Interaction bubble = bubbles.remove(mountId);
        if (bubble == null) {
            return;
        }
        bubbleIds.remove(bubble.getUniqueId());
        if (bubble.isValid()) {
            bubble.remove();
        }
    }

    /** 两名玩家是否在同一串头顶骑乘里。 */
    public boolean inSameStack(Player a, Player b) {
        return chainContains(a, b) || chainContains(b, a);
    }

    private boolean chainContains(Player base, Player other) {
        Player current = base;
        for (int depth = 0; depth < 32 && current != null; depth++) {
            if (current.equals(other)) {
                return true;
            }
            // 只读查询：推挤事件里不能顺手清理，否则会在遍历实体时改实体
            Seat seat = seatsByRider.get(current.getUniqueId());
            current = seat == null ? null : Bukkit.getPlayer(seat.mountId);
        }
        return false;
    }

    // ---------- 计分板队伍：玩家之间不互相挤 ----------

    /** 玩家之间的挤压由计分板队伍的 COLLISION_RULE 控制（客户端生效），setCollidable 管不到。 */
    private void applyNoCollision(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        org.bukkit.scoreboard.ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return;
        }
        Scoreboard main = manager.getMainScoreboard();
        addToNoCollideTeam(main, player.getName());
        Scoreboard current = player.getScoreboard();
        if (current != null && current != main) {
            addToNoCollideTeam(current, player.getName());
        }
    }

    private void addToNoCollideTeam(Scoreboard board, String name) {
        Team team = board.getTeam(NO_COLLIDE_TEAM);
        if (team == null) {
            team = board.registerNewTeam(NO_COLLIDE_TEAM);
        }
        team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        if (!team.hasEntry(name)) {
            team.addEntry(name);
        }
    }

    private void clearNoCollision(Player player) {
        if (player == null) {
            return;
        }
        org.bukkit.scoreboard.ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return;
        }
        Scoreboard main = manager.getMainScoreboard();
        removeFromNoCollideTeam(main, player.getName());
        Scoreboard current = player.getScoreboard();
        if (current != null && current != main) {
            removeFromNoCollideTeam(current, player.getName());
        }
    }

    private void removeFromNoCollideTeam(Scoreboard board, String name) {
        Team team = board.getTeam(NO_COLLIDE_TEAM);
        if (team != null) {
            team.removeEntry(name);
        }
    }

    /** 被外部从座位上弄下来（Shift 原生下车、座位被删）时清理。 */
    public void handleDismount(Player rider, Entity dismounted) {
        Seat seat = seatsByRider.get(rider.getUniqueId());
        if (seat != null && seat.stand.equals(dismounted)) {
            dismissRider(rider.getUniqueId());
        }
    }

    /** 换世界后调用：离开主城世界就把自己身上和身上的都放下来。 */
    public void handleWorldChange(Player player) {
        if (!plugin.settings().isAllowedWorld(player.getWorld())) {
            dropAbove(player);
            dropSelf(player);
        }
    }

    private void cleanupLeftovers() {
        for (World world : Bukkit.getWorlds()) {
            for (ArmorStand stand : world.getEntitiesByClass(ArmorStand.class)) {
                if (stand.getScoreboardTags().contains(SEAT_TAG)) {
                    stand.remove();
                }
            }
            for (Interaction interaction : world.getEntitiesByClass(Interaction.class)) {
                if (interaction.getScoreboardTags().contains(BUBBLE_TAG)) {
                    interaction.remove();
                }
            }
        }
    }
}
