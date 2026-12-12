package com.hub.session;

import com.hub.api.CombatRule;
import com.hub.api.CombatRules;
import com.hub.diagnostics.Failures;
import com.hub.room.RoomManager;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 一局对局的基类 —— {@code docs/框架不变量.md} 的 <b>I4（生命周期唯一出口）</b> 与
 * <b>I5（状态转移封闭）</b> 的落地。
 *
 * <p>设计要点（都是刻意的）：
 *
 * <ol>
 *   <li>{@link #end(EndReason)} 是 <b>final</b>：子类没法"忘记"取消任务、忘记摘归属链。
 *       子类只能实现 {@link #onStart()} 与 {@link #onEnd(EndReason)}。</li>
 *   <li>{@code end} <b>幂等</b>：第二次调用只记一条警告，不重复结算（"时间到"和"最后一人退出"
 *       可能同时触发，抛异常会让玩家看到报错）。</li>
 *   <li>计时器/倒计时一律经 {@link #ownTask(BukkitTask)} 登记，{@code end} 时统一取消。
 *       对应 {@code nonebot-plugin-shitbot/docs/命令框架.md} 3.5 的 {@code unlock()} 取消 {@code _inner_tasks}。</li>
 *   <li>状态私有，只能经 {@link #enterWaiting()} / {@link #enterRunning()} / {@link #enterEnding()} 推进，
 *       非法转移抛异常而不是静默。</li>
 * </ol>
 *
 * <p>典型用法：
 * <pre>
 * final class HillKingSession extends GameSession {
 *     HillKingSession(...) { super("hillking", ""); }
 *     &#64;Override protected void onStart() { ownTask(scheduler.runTaskTimer(plugin, this::tick, 0L, 20L)); }
 *     &#64;Override protected void onEnd(EndReason reason) { if (reason.recordsScore()) award(); }
 * }
 * </pre>
 */
public abstract class GameSession {

    private final String gameKey;
    private final String arenaName;
    private GameSession parent;
    private final List<GameSession> children = new ArrayList<>();
    private final Set<UUID> players = new LinkedHashSet<>();
    private Set<UUID> returning = Set.of();
    private final Set<BukkitTask> tasks = new LinkedHashSet<>();
    /** 环境规则开关（I3 的"环境类"部分），由子类在构造里声明，见 {@link SessionRules}。 */
    private final SessionRules rules = new SessionRules();
    /** 裁决器（I3 的"区域类"部分：伤害/破坏/放置/交互/移动），见 {@link SessionArbiter}。 */
    private final SessionArbiter arbiter = new SessionArbiter(this);
    private final long createdAt = System.currentTimeMillis();

    private volatile SessionState state = SessionState.CREATED;
    private EndReason endReason;
    private long endedAt;

    /**
     * 这条对局绑定的**房间**（可能为 null = 不在房间里跑）。
     *
     * <p>为什么由框架盖章：房间是框架造的，游戏自己不知道"我在哪个房间"。
     * 对局结束时框架要靠它判断"该不该销毁房间"（D25：对局结束 → 房间销毁）。
     * 只有**房间的拥有者**（{@code room.game() == gameKey()}）才能销毁，见
     * {@link com.hub.room.RoomManager#deleteOwnedBy(String, String)}。
     */
    private String roomId;

    protected GameSession(String gameKey, String arenaName) {
        this(gameKey, arenaName, null);
    }

    /** 创建子对局（框架内部用，负责挂 parent）。 */
    protected GameSession(String gameKey, String arenaName, GameSession parent) {
        this(gameKey, arenaName, parent, com.hub.room.RoomContext.roomIdOf(gameKey));
    }

    /** 显式绑定房间。用 null 表示持久场地，不读取共享的命令上下文。 */
    protected GameSession(String gameKey, String arenaName, GameSession parent, String roomId) {
        if (gameKey == null || gameKey.isBlank()) {
            throw new IllegalArgumentException("GameSession 必须有 gameKey");
        }
        this.gameKey = gameKey;
        this.arenaName = arenaName == null ? "" : arenaName;
        this.parent = parent;
        this.roomId = parent != null && parent.roomId != null ? parent.roomId : roomId;
        rules.combat = parent != null && parent.roomId != null ? parent.combatRule() : resolveCombat(roomId);
        if (parent != null) {
            if (parent.endReason != null || parent.state.isClosed()) {
                throw new IllegalStateException("不能在已结束的会话下创建子局");
            }
            parent.children.add(this);
        }
        Sessions.track(this);
    }

    // ---------- 身份 / 查询 ----------

    /** 这条对局绑定的房间 id；null = 不在房间里跑。 */
    public final String roomId() {
        return roomId;
    }

    /** 框架盖章（游戏一般不需要调用）。 */
    public final void bindRoom(String id) {
        if (id != null && !id.isBlank()) {
            if (state == SessionState.CREATED || state == SessionState.WAITING) {
                rules.combat = resolveCombat(id);
            }
            this.roomId = id;
        }
    }

    private CombatRule resolveCombat(String id) {
        RoomManager.Room room = RoomManager.room(id);
        return room == null || room.game().isBlank() ? CombatRules.resolve(gameKey, null) : room.combatRule();
    }

    public final CombatRule combatRule() {
        return rules.combat;
    }

    /** 等待、旁观、结束阶段及离开房间世界后都不应用额外机制。 */
    public final boolean isCombatant(Player p) {
        if (state != SessionState.RUNNING || endReason != null || !has(p.getUniqueId())
                || PlayerSessions.sessionOf(p.getUniqueId()) != this || p.isDead()
                || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return false;
        }
        if (roomId != null) {
            RoomManager.Room room = RoomManager.room(p.getWorld().getName());
            if (room == null || !room.roomId.equals(roomId)) {
                return false;
            }
        }
        return participatesInCombat(p);
    }

    /** 有独立待复活或淘汰状态的玩法在这里声明，不必在各处手动开关战斗插件。 */
    protected boolean participatesInCombat(Player p) {
        return true;
    }

    public final String gameKey() {
        return gameKey;
    }

    public final String arenaName() {
        return arenaName;
    }

    /**
     * 被父级收养（委派场景用）。
     *
     * <p>为什么需要：子小游戏被派对叫起来时，它的会话是**自己 new 出来的**，创建时并不知道父级
     * （改所有游戏的构造签名代价太大）。所以允许在"还没人加入"时补挂父级 ——
     * 这与 D17 允许的嵌套形态一致：派对（父）⊃ 当前子游戏（子）。
     *
     * @return 是否挂上了（已经有父级 / 不是空会话时返回 false，幂等且不覆盖）
     */
    public final boolean adoptUnder(GameSession newParent) {
        if (newParent == null || newParent == this || this.parent != null || endReason != null
                || state.isClosed() || newParent.endReason != null || newParent.state.isClosed()
                || isAncestorOrDescendant(newParent)) {
            return false;
        }
        if (!players.isEmpty()) {
            return false;   // 已经有人了再改父子关系会打乱归属链，宁可不挂
        }
        if (newParent.roomId != null) {
            if (roomId != null && !newParent.roomId.equals(roomId)) {
                return false;
            }
            roomId = newParent.roomId;
            rules.combat = newParent.combatRule();
        }
        this.parent = newParent;
        newParent.children.add(this);
        return true;
    }

    public final GameSession parent() {
        return parent;
    }

    public final List<GameSession> children() {
        return Collections.unmodifiableList(children);
    }

    public final SessionState state() {
        return state;
    }

    /** 还在进行（未结束）。 */
    public final boolean isActive() {
        return state != SessionState.ENDED;
    }

    /** 结束原因；还没结束时为 null。 */
    public final EndReason endReason() {
        return endReason;
    }

    public final long createdAt() {
        return createdAt;
    }

    public final long endedAt() {
        return endedAt;
    }

    /** 参与者（只读）。 */
    public final Set<UUID> players() {
        return Collections.unmodifiableSet(players);
    }

    /** 仅在子局的 onEnd 内有效。玩家仍有父局席位时，回城调用只做子局清理。 */
    public static boolean returningToParent(UUID id) {
        GameSession owner = PlayerSessions.sessionOf(id);
        if (owner != null && owner.endReason == null && owner.has(id)) {
            for (GameSession child : owner.children) {
                if (child.returning.contains(id)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 给人看的一行描述：{@code hillking @world_mini_game [RUNNING] 3 人}。 */
    public String describe() {
        return gameKey + (arenaName.isEmpty() ? "" : "/" + arenaName)
                + " [" + state + "] " + players.size() + " 人"
                + (endReason == null ? "" : " 结束原因=" + endReason);
    }

    // ---------- 状态推进（受转移表约束）----------

    /** CREATED → WAITING。 */
    protected final void enterWaiting() {
        transition(SessionState.WAITING);
    }

    /** WAITING → RUNNING，并调用 {@link #onStart()}。 */
    protected final void enterRunning() {
        // **幂等**：重复 start 是正常现象（控制台重试、脚本补发、玩家连点），
        // 以前这里直接 transition → "RUNNING -> RUNNING" 抛 IllegalStateException，
        // 整个命令报错（实测：FootballArena 的控制台开局，2026-11-06）。
        // 注意：其它非法转移（例如 ENDED 之后再 start）仍然抛异常，I5 的封闭性不变。
        if (state == SessionState.RUNNING) {
            return;
        }
        if (state != SessionState.WAITING) {
            throw new IllegalStateException("非法状态转移：" + gameKey + " " + state + " -> RUNNING");
        }
        transition(SessionState.RUNNING);
        try {
            if (!CombatRules.available(combatRule())) {
                throw new IllegalStateException("战斗规则不可用 " + combatRule().id());
            }
            onStart();
            players.forEach(CombatRules::refresh);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".onStart/" + arenaName, ex);
            end(EndReason.ERROR);
        }
    }

    /** RUNNING → ENDING。 */
    protected final void enterEnding() {
        transition(SessionState.ENDING);
        players.forEach(CombatRules::refresh);
    }

    /** 转移表：不在表里的转移抛异常（I5）。 */
    private void transition(SessionState to) {
        if (!allowed(state, to)) {
            throw new IllegalStateException("非法状态转移：" + gameKey + " " + state + " -> " + to);
        }
        state = to;
    }

    /** 转移表本身在 {@link SessionState#canTransitionTo}（可单测），这里只做委托。 */
    private static boolean allowed(SessionState from, SessionState to) {
        return SessionState.canTransitionTo(from, to);
    }

    // ---------- 生命周期：唯一出口 ----------

    /**
     * 结束这个对局。**幂等**：已结束的再调只记一条警告。
     *
     * <p>收场顺序固定（不允许子类改变）：
     * <ol>
     *   <li>递归 end 所有子对局</li>
     *   <li>取消本会话持有的全部 {@link BukkitTask}</li>
     *   <li>把所有参与者从归属链上摘下</li>
     *   <li>调 {@link #onEnd(EndReason)}</li>
     *   <li>置 ENDED，并通知父对局</li>
     * </ol>
     */
    public final void end(EndReason reason) {
        EndReason why = reason == null ? EndReason.ABORT : reason;
        if (endReason != null) {
            // D6：重复 end 是**幂等**的正常路径 —— 最典型的来源是"父对局收场递归到已经结束的子会话"
            // （派对打完最后一局 -> 子游戏先收尾 -> 派对再收场 -> 父死子必死把子会话又 end 一次）。
            // 这种情况**不能记 Failures**：那会刷满 doctor，把真异常淹掉（实测已踩）。
            org.bukkit.Bukkit.getLogger().info("[" + gameKey + "] 会话正在收场或已结束（" + endReason
                    + "），忽略本次 " + why);
            return;
        }
        this.endReason = why;

        // 1) 父死子必死
        for (GameSession child : new ArrayList<>(children)) {
            if (child.state == SessionState.ENDED) {
                continue;   // 已经结束的子会话不再递归（幂等，也不必打日志）
            }
            try {
                child.end(why);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn(gameKey + ".结束子对局/" + child.gameKey(), ex);
            }
        }

        // 2) 取消自己持有的任务 + 注销裁决器（I3：会话没了就不该再有人对事件表态）
        cancelOwnedTasks();
        arbiter.clear();

        // 3) 摘归属链
        if (parent != null) {
            returning = Set.copyOf(players);
        }
        for (UUID id : new ArrayList<>(players)) {
            PlayerSessions.detachMember(id, this);
            CombatRules.refresh(id);
        }
        players.clear();

        // 4) 子类收场
        if (state != SessionState.ENDING && allowed(state, SessionState.ENDING)) {
            state = SessionState.ENDING;
        }
        try {
            com.hub.room.RoomContext.runIn(roomId, () -> onEnd(why));
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".onEnd/" + arenaName, ex);
        } finally {
            returning = Set.of();
        }

        // 5) **销毁对局房间**（D25）：这是"房间与对局 1:1"的唯一出口。
        //    只销毁**自己拥有的**房间（房间的 game == 本对局 game）：
        //    派对房间归派对所有，被委派的子游戏结束时不能把派对房间删掉。
        //    放在这里而不是各游戏里，是因为游戏不知道房间归属（R2：单一写者）。
        if (roomId != null) {
            try {
                com.hub.room.RoomManager.deleteOwnedBy(roomId, gameKey);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn(gameKey + ".销毁房间/" + roomId, ex);
            }
        }

        // 6) 终态 + 通知父
        state = SessionState.ENDED;
        endedAt = System.currentTimeMillis();
        if (parent != null) {
            try {
                parent.onChildEnded(this, why);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn(gameKey + ".通知父对局/" + arenaName, ex);
            }
        }
    }

    /** 进入 RUNNING 之前调一次（发装备、传送、起计时器）。实现里应当用 {@link #ownTask} 登记任务。 */
    protected abstract void onStart();

    /**
     * 收场。**必须按 reason 分流**：{@code reason.recordsScore()} 为 true 时才记成绩。
     * 这里不要再碰 {@code state}，也不要再调 {@link #end}。
     */
    protected abstract void onEnd(EndReason reason);

    /** 子对局结束时回调（默认什么都不做；编排器覆盖它来推进下一轮）。 */
    protected void onChildEnded(GameSession child, EndReason reason) {
    }

    // ---------- 生命周期 / 环境钩子（I3：游戏不再自己写 @EventHandler） ----------

    /**
     * 本局的**环境规则**（不掉饥饿 / 不掉落 …）。在构造里声明，例：
     * {@code rules().noItemDrop(true)}。
     *
     * <p>这些规则由框架的单一裁决入口 {@link SessionEvents} 执行，
     * 游戏模块里**不要再**写 {@code FoodLevelChangeEvent} / {@code PlayerDropItemEvent} 处理器。
     */
    protected final SessionRules rules() {
        return rules;
    }

    /**
     * 本局的**裁决器**（I3 的 C 类：伤害 / 破坏 / 放置 / 交互 / 移动）。
     *
     * <p>在这里声明"这类事件在本局归我管"，框架就只把**归属本局**的那些事件派发过来，
     * 游戏模块里不用再写 {@code @EventHandler}。会话结束时框架自动清空，不必手动注销。
     *
     * <p>详见 {@code docs/区域裁决设计.md}。
     */
    protected final SessionArbiter arbiter() {
        return arbiter;
    }

    /** 裁决器的只读视图（`/hub doctor` 的 `[裁决]` 段用，R3：声明了什么要看得见）。 */
    public final SessionArbiter arbiterView() {
        return arbiter;
    }

    /**
     * 参与者**下线**（{@code PlayerQuitEvent}）。在框架把它从归属链摘掉**之前**调用，
     * 所以实现里看到的仍是"他还在局内"的状态。
     *
     * <p>框架随后会自动 {@code leave}（"忘了接 leave"那一类泄漏从结构上消失），
     * 所以实现里<b>不需要</b>再调 {@link #leave(Player)} —— 调了也只是幂等的空操作。
     */
    protected void onPlayerQuit(Player p) {
    }

    /**
     * 参与者**死亡**（{@code PlayerDeathEvent}）。只派发给"这个玩家所属的那个会话"，
     * 所以实现里不必再判断"他在不在我的场地/世界里"。
     */
    protected void onPlayerDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
    }

    /**
     * 参与者**重生**（{@code PlayerRespawnEvent}）。同样只派发给所属会话，
     * 实现里可以直接改 {@code event.setRespawnLocation(...)}。
     */
    protected void onPlayerRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
    }

    // ---------- C 类：原始事件钩子（只派发给归属本局的事件） ----------

    /**
     * 参与者**右键/左键**（{@code PlayerInteractEvent}），只派发给所属会话。
     *
     * <p>为什么给**原始事件**而不是语义：交互里游戏要看的东西太多（`getAction()` /
     * `getHand()` / `getClickedBlock()` / 物品元数据…），抽成语义反而丢信息。
     * 这条钩子的目的很单纯 —— **把 listener 从游戏模块搬走**，函数体可以逐字搬过来。
     * 只是"一条简单规则"（如"本局禁交互"）时用 {@link #arbiter()} 更省事。
     */
    protected void onPlayerInteract(org.bukkit.event.player.PlayerInteractEvent event) {
    }

    /** 常驻区域可处理访客的交互，访客无需先加入对局。 */
    protected boolean handlesVisitor(Player player) {
        return false;
    }

    /** 对带有本游戏标记的消耗品保持裁决权。 */
    protected boolean ownsConsumable(org.bukkit.inventory.ItemStack item) {
        return false;
    }

    /** 场地可声明自己发出的特殊投掷物。 */
    protected boolean ownsProjectile(org.bukkit.entity.Projectile projectile) {
        return false;
    }

    /** 射出后仍由本局管理、只用于计分的抛射物。 */
    protected boolean blocksProjectileDamage(org.bukkit.entity.Projectile projectile) {
        return false;
    }

    /** 实体专用交互（例如主城排行榜的翻页按钮）。 */
    protected boolean ownsInteraction(org.bukkit.entity.Entity entity) {
        return false;
    }

    /** 一个游戏同时有多份持久场地会话时，可精确匹配声明的场地。 */
    protected boolean ownsRegion(com.hub.region.ArenaRegion region) {
        return true;
    }

    /** 由场地会话判断局外玩家能否在其区域内放置或破坏方块。 */
    protected boolean protectsArenaBlocks() {
        return false;
    }

    /** 右键方块由目标区域的会话裁决。 */
    protected boolean protectsArenaInteractions() {
        return false;
    }

    /** 动态搭建设施可以保护自己正在跟踪的方块，包括路线边界外的方块。 */
    protected boolean ownsPlacedBlock(org.bukkit.block.Block block) {
        return false;
    }

    /** 破坏方块由记录该方块的会话裁决，无记录时交给玩家当前会话。 */
    protected void onBlockBreak(org.bukkit.event.block.BlockBreakEvent event) {
    }

    /** 参与者**放置方块**（{@code BlockPlaceEvent}），只派发给所属会话。 */
    protected void onBlockPlace(org.bukkit.event.block.BlockPlaceEvent event) {
    }

    /** 参与者**移动**（{@code PlayerMoveEvent}），只派发给所属会话。**每 tick 都触发，别做重活**。 */
    protected void onPlayerMove(org.bukkit.event.player.PlayerMoveEvent event) {
    }

    /** 参与者受到**伤害**（原始事件；语义版见 {@link #arbiter()}）。 */
    protected void onEntityDamage(org.bukkit.event.entity.EntityDamageEvent event) {
    }

    final void firePlayerInteract(org.bukkit.event.player.PlayerInteractEvent event) {
        try {
            onPlayerInteract(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".交互/" + arenaName, ex);
        }
    }

    final void fireBlockBreak(org.bukkit.event.block.BlockBreakEvent event) {
        try {
            onBlockBreak(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".破坏/" + arenaName, ex);
        }
    }

    final void fireBlockPlace(org.bukkit.event.block.BlockPlaceEvent event) {
        try {
            onBlockPlace(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".放置/" + arenaName, ex);
        }
    }

    final void firePlayerMove(org.bukkit.event.player.PlayerMoveEvent event) {
        try {
            onPlayerMove(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".移动/" + arenaName, ex);
        }
    }

    final void fireEntityDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        try {
            onEntityDamage(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".伤害/" + arenaName, ex);
        }
    }

    /**
     * **兜底钩子**：任何被框架桥接过来的事件，只派发给归属本局的那一个会话。
     *
     * <p>为什么要有它：剩下的处理器里有不少"孤例"（`PlayerEggThrowEvent`、
     * `BlockBurnEvent`、`ItemSpawnEvent`…），为每一种都加一个专用钩子不划算。
     * 用这一个方法 + `instanceof` 就能把它们全部搬出游戏模块（I3 要求：监听器只在框架里注册）。
     *
     * <p>约定：**只有归属本局的事件会被派发过来**，所以这里不需要再判断"是不是我的场地"。
     * 拿不准归属的事件（例如没有任何玩家参与、也不在任何已声明区域内）**不会**被派发。
     */
    protected void onGameEvent(org.bukkit.event.Event event) {
    }

    /** 观察裁决后的原始事件，用于词条及动作计数。 */
    protected void onObservedAction(Player player, org.bukkit.event.Event event) {
    }

    final void fireObservedAction(Player player, org.bukkit.event.Event event) {
        try {
            onObservedAction(player, event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".观察动作/" + event.getEventName(), ex);
        }
    }

    /**
     * **公共区事件要不要也派给本会话**（默认 false）。
     *
     * <p>为什么需要：有些交互发生在"还没有任何对局"的时候——典型是 HTF 的**建场木棍**：
     * 地图还没建出来，自然没有区域归属，框架的区域派发到不了任何会话。
     * 这类会话自己声明需要公共区事件，框架就把**未归属**的交互也送过来（见
     * {@code RegionEvents#onInteract} 的兜底分支）。
     *
     * <p>约定：**只有交互（{@code PlayerInteractEvent}）会这样做**，其它事件类型仍严格按归属派发；
     * 拿到事件后请自己判断"是不是我的"（例如"这个玩家正在建场吗"）。
     */
    protected boolean wantsPublicEvents() {
        return false;
    }

    /** 公共区兜底派发（只给同包的 RegionEvents 用）。 */
    final void firePublicEvent(org.bukkit.event.Event event) {
        if (wantsPublicEvents()) {
            fireGameEvent(event);
        }
    }

    final void fireGameEvent(org.bukkit.event.Event event) {
        try {
            onGameEvent(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".事件/" + event.getClass().getSimpleName(), ex);
        }
    }

    // 派发入口：只给同包的 SessionEvents 用，游戏侧不接触。

    final void firePlayerQuit(Player p) {
        try {
            onPlayerQuit(p);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".下线/" + arenaName, ex);
        }
    }

    final void firePlayerDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        try {
            onPlayerDeath(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".死亡/" + arenaName, ex);
        }
    }

    final void firePlayerRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        try {
            onPlayerRespawn(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".重生/" + arenaName, ex);
        }
    }

    /**
     * 参与者**试图丢弃物品**（{@code PlayerDropItemEvent}），在框架的 {@link SessionRules} 之前派发。
     *
     * <p>为什么需要它：约一半的游戏只禁**自己的道具**（回城床 / 开始纸 / 球 / 咸鱼 / 手上的 TNT…），
     * 其余物品允许丢（挖矿类要把多余的方块丢掉）。一个 boolean 表达不了这种"按物品判断"的规则，
     * 所以这类游戏覆盖本钩子，自己看 {@code event.getItemDrop()} 决定要不要
     * {@code setCancelled(true)} —— 但**监听器**仍然只在框架里注册一处（I3 的目的就是这个）。
     */
    protected void onPlayerDropItem(org.bukkit.event.player.PlayerDropItemEvent event) {
    }

    final void firePlayerDropItem(org.bukkit.event.player.PlayerDropItemEvent event) {
        try {
            onPlayerDropItem(event);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(gameKey + ".掉物品/" + arenaName, ex);
        }
    }

    // ---------- 参与者 ----------

    /** other 是否与本会话存在父子关系（派对嵌套是允许的，不算冲突）。 */
    private boolean isAncestorOrDescendant(GameSession other) {
        for (GameSession p = this.parent; p != null; p = p.parent) {
            if (p == other) {
                return true;
            }
        }
        for (GameSession p = other.parent; p != null; p = p.parent) {
            if (p == this) {
                return true;
            }
        }
        return false;
    }

    /**
     * 加入。会把玩家挂到归属链；冲突时不把异常抛给玩家看，而是记 {@code Failures} 并 return false。
     *
     * @return true = 成功加入；false = 状态不允许 / 归属冲突
     */
    public final boolean join(Player p) {
        if (p == null) {
            return false;
        }
        if (endReason != null || state.isClosed() || state == SessionState.CREATED) {
            return false;
        }
        // 玩家已经在**另一个并列对局**里 —— 这是正常的玩家操作（在 GUI 里点了别的游戏），
        // 不是程序错误，所以**不记 Failures**（那是给真异常用的，混进去会把 doctor 刷满、
        // 让真正的问题被淹掉）。这里留一行 INFO 足够定位。
        // **父级委派**：子游戏被派对叫起来时，先把自己的会话挂到派对会话下，
        // 这样归属链是"派对 ⊃ 子游戏"（I1 允许嵌套），下面的并列检查才不会误杀。
        com.hub.room.GameDelegation.Task task = com.hub.room.GameDelegation.forPlayer(p.getUniqueId());
        if (task != null && gameKey.equals(task.game()) && task.parentSession() != null
                && parent != task.parentSession()) {
            if (!adoptUnder(task.parentSession())) {
                org.bukkit.Bukkit.getLogger().info("[" + gameKey + "] 委派加入：" + p.getName()
                        + " 无法绑定该派对，已拒绝加入");
                return false;
            }
            org.bukkit.Bukkit.getLogger().info("[" + gameKey + "] 委派加入：" + p.getName()
                    + " 会话已挂到父对局 " + parent.gameKey() + " 下");
        }
        List<GameSession> chain = PlayerSessions.chainOf(p.getUniqueId());
        for (GameSession other : chain) {
            if (other != this && !isAncestorOrDescendant(other)) {
                org.bukkit.Bukkit.getLogger().info("[" + gameKey + "] " + p.getName()
                        + " 已在 " + other.gameKey() + " 里（" + other.state() + "），本次加入被拒绝");
                return false;
            }
        }
        try {
            PlayerSessions.attach(p, this);
        } catch (IllegalStateException ex) {
            // 走到这里说明上面那段没拦住 —— 真的不一致了，才值得记 Failures
            Failures.recordAndWarn(gameKey + ".加入归属冲突", ex);
            return false;
        }
        players.add(p.getUniqueId());
        CombatRules.refresh(p);
        return true;
    }

    /**
     * 个人退出（不影响其他人）。从归属链摘下；**最后一个人走了就 {@code end(ABORT)}**。
     */
    public final void leave(Player p) {
        if (p == null) {
            return;
        }
        UUID id = p.getUniqueId();
        if (!players.remove(id)) {
            return;
        }
        PlayerSessions.detachMember(id, this);
        CombatRules.refresh(p);
        if (players.isEmpty() && !state.isClosed() && endWhenEmpty()) {
            end(EndReason.ABORT);
        }
    }

    /** 保留掉线席位的对局可以自行管理空房间超时。 */
    protected boolean endWhenEmpty() {
        return true;
    }

    /** 默认进行中的房间仅供观战。允许补位的游戏可以判断这个玩家是否还有席位。 */
    public boolean acceptsLateJoin(Player player) {
        return false;
    }

    /** 参与者是否在本局（含等待室阶段）里。 */
    public final boolean has(UUID id) {
        return id != null && players.contains(id);
    }

    // ---------- 资源持有 ----------

    /** 登记一个任务：{@code end} 时统一取消。游戏里别再自己存 task 字段。 */
    protected final BukkitTask ownTask(BukkitTask task) {
        if (task != null) {
            tasks.add(task);
        }
        return task;
    }

    /** 取消本会话登记的全部任务（{@code end} 会自动调；一般不用手动调）。 */
    protected final void cancelOwnedTasks() {
        for (BukkitTask t : new ArrayList<>(tasks)) {
            try {
                t.cancel();
            } catch (RuntimeException ex) {
                Failures.record(gameKey + ".取消任务", ex);
            }
        }
        tasks.clear();
    }

    // ---------- 子对局 ----------

    /** 兼容原编排接口，和 adoptUnder 一样双向登记，拒绝环和重复挂载。 */
    protected final void adopt(GameSession child) {
        if (child != null && child.parent() != this && !child.adoptUnder(this)) {
            throw new IllegalStateException("无法挂载子会话 " + child.describe());
        }
    }

    // ---------- 供 doctor / 冒烟台 ----------

    /** 当前所有活动会话（静态快照）。 */
    public static List<GameSession> activeSessions() {
        return Sessions.active();
    }

    @Override
    public String toString() {
        return "GameSession{" + describe() + "}";
    }
}
