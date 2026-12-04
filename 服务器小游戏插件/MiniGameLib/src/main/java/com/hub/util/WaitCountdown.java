package com.hub.util;

import com.hub.room.GameDelegation;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 等待室自动开局倒计时（四个小游戏原来各抄一份 updateWaitCountdown/startWait/cancelWait）。
 * <p>
 * 规则（与原来完全一致）：
 * <ul>
 *   <li>队列里有 OP → 暂停自动倒计时，等 OP 手动开始；</li>
 *   <li>人数 &lt; min → 取消倒计时；</li>
 *   <li>所有等待玩家都点了“准备” → 3 秒后开始（{@link #giveReadyItem} /
 *       {@link #toggleReady}，道具与右键处理见 {@link ReadyItems}）；</li>
 *   <li>人数 ≥ max → 3 秒后开始（已在跑的 30 秒倒计时会缩短为 3 秒）；</li>
 *   <li>人数达标但未满 → 30 秒倒计时；加人/退人都不重置正在跑的倒计时。</li>
 * </ul>
 * 每个场地一个实例（按场名区分）。
 */
public final class WaitCountdown {

    /** 满足最小人数后启动的自动开始倒计时（秒）。 */
    public static final int WAIT_SECONDS = 30;
    /** 人数满时立即开始所用的倒计时（秒）。 */
    public static final int FULL_SECONDS = 3;

    /** 插件侧需要提供的信息与回调。 */
    public interface Host {

        /** 当前等待中的玩家（用于发动作栏提示）。 */
        Collection<UUID> waitingPlayers();

        int minPlayers();

        int maxPlayers();

        /** 队列里是否有 OP（有则暂停自动开局）。 */
        boolean hasOpQueued();

        /** 每秒刷新提示（一般发动作栏）。 */
        void onTick(long secondsLeft);

        /** 提示性消息（开始倒计时 / OP 在队列中），可为空实现。 */
        void onMessage(String message);

        /** 倒计时归零 → 开始游戏（调用插件内部无权限校验的开局方法）。 */
        void onStart();

        // ---------- 目标流程（D21，上游已同意）的可选钩子 ----------
        // 全部**默认关闭**，所以现有 24 个游戏的行为一个字节都不变；
        // 游戏想切到 D21，只要覆盖下面这几个方法。

        /** 是否启用「主持人流程」（默认 false = 上游行为）。 */
        default boolean hostFlow() {
            return false;
        }

        /** 达标后的倒计时秒数（默认 30；D21 想用 300 就覆盖这里）。 */
        default int waitSeconds() {
            return WAIT_SECONDS;
        }

        /** 等待队列**按加入顺序**（主持人 = 第一个）。默认直接取 waitingPlayers。 */
        default List<UUID> waitingOrder() {
            return List.copyOf(waitingPlayers());
        }

        /**
         * 倒计时归零但**没有人开始**时触发（仅 hostFlow 生效）。
         *
         * <p>D21 的规定是：**把主持人踢出游戏**（而不是自动开局）。插件在这个回调里
         * 把人移出队列即可；倒计时不会自动重启，等剩下的人构成新的等待队列后再 update。
         */
        default void onHostTimeout(UUID host) {
        }

        /** 倒计时开始时的文案（默认与原实现一致，需要不同说法可以覆盖）。 */
        default String startMessage(int seconds) {
            return "&6" + seconds + "s 后自动开始…";
        }

        /** 队列里有 OP 时的文案（默认与原实现一致）。 */
        default String opQueuedMessage() {
            return "&7OP 在队列中，等待手动开始。";
        }
    }

    private final Plugin plugin;
    private final Host host;

    private boolean suppressed() {
        return GameDelegation.includesPlayers(host.waitingPlayers());
    }

    private BukkitTask task;
    private long endMs;
    /** 已点过“准备”的玩家（只保留还在等待室里的人）。 */
    private final Set<UUID> ready = new HashSet<>();

    public WaitCountdown(Plugin plugin, Host host) {
        this.plugin = plugin;
        this.host = host;
    }

    /** 人数/状态变化后调用：该启动就启动，该缩短就缩短，该取消就取消。 */
    public void update() {
        pruneReady();
        if (suppressed()) {
            cancel();
            return;
        }
        if (host.hasOpQueued()) {
            // 保留 OP 手动开始：每次刷新都提示一次（与各插件原来的写法一致）
            cancel();
            host.onMessage(host.opQueuedMessage());
            return;
        }
        int size = host.waitingPlayers().size();
        int min = host.minPlayers();
        int max = host.maxPlayers();
        if (size < min) {
            cancel();
        } else if (host.hostFlow()) {
            if (!isRunning()) {
                start(Math.max(1, host.waitSeconds()));
            }
        } else if (allReady() || size >= max) {
            // 兼容旧等待流程：全员准备或满员时缩短到 3 秒。
            if (!isRunning() || remainingSeconds() > FULL_SECONDS) {
                start(FULL_SECONDS);
            }
        } else if (!isRunning()) {
            start(WAIT_SECONDS);
        }
    }

    /** 启动/重启倒计时。 */
    public void start(int seconds) {
        if (suppressed()) {
            return;
        }
        cancel();
        endMs = System.currentTimeMillis() + seconds * 1000L;
        host.onMessage(host.startMessage(seconds));
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long left = remainingSeconds();
            if (left <= 0) {
                cancel();
                if (host.hostFlow()) {
                    // D21：倒计时结束还没人开始 -> 主持人被踢，**不自动开局**
                    UUID hostId = currentHost();
                    if (hostId != null) {
                        host.onHostTimeout(hostId);
                    }
                    return;
                }
                ready.clear();
                ReadyItems.retain(this, List.of());
                host.onStart();
                return;
            }
            host.onTick(left);
        }, 20L, 20L);
    }

    public void cancel() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        endMs = 0L;
    }

    /**
     * 当前主持人 = 等待队列里**最早加入**的那个人；队列空则 null。
     *
     * <p>依赖 {@link Host#waitingOrder()} 的顺序（各游戏用 LinkedHashSet 存队列，天然有序）。
     */
    /** 调试用：当前是否主持人流程。 */
    public boolean hostFlowForDebug() {
        return host.hostFlow();
    }

    public UUID currentHost() {
        List<UUID> order = host.waitingOrder();
        return order == null || order.isEmpty() ? null : order.get(0);
    }

    public boolean isRunning() {
        return task != null;
    }

    /** 剩余秒数（不小于 0）。 */
    public long remainingSeconds() {
        if (endMs <= 0L) {
            return 0L;
        }
        return Math.max(0L, (endMs - System.currentTimeMillis()) / 1000L);
    }

    // ---------- 准备道具 ----------

    /**
     * 普通等待流程在发放等待物品时给玩家准备道具。
     */
    public void giveReadyItem(Player player) {
        if (player == null || host.hostFlow() || GameDelegation.includesPlayer(player.getUniqueId())) {
            return;
        }
        UUID id = player.getUniqueId();
        ready.remove(id);
        ReadyItems.bind(id, this);
        player.getInventory().setItem(ReadyItems.SLOT, ReadyItems.icon(false));
    }

    /** 右键准备道具：在“已准备 / 未准备”之间切换，并刷新倒计时。 */
    public void toggleReady(Player player) {
        if (player == null || host.hostFlow() || GameDelegation.includesPlayer(player.getUniqueId())) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!host.waitingPlayers().contains(id)) {
            return;
        }
        boolean nowReady;
        if (ready.remove(id)) {
            nowReady = false;
        } else {
            ready.add(id);
            nowReady = true;
        }
        player.getInventory().setItem(ReadyItems.SLOT, ReadyItems.icon(nowReady));
        int total = host.waitingPlayers().size();
        if (nowReady) {
            host.onMessage("&a" + player.getName() + " &7已准备 &8(" + readyCount() + "/" + total + ")");
        } else {
            host.onMessage("&e" + player.getName() + " &7取消准备 &8(" + readyCount() + "/" + total + ")");
        }
        update();
    }

    /** 玩家离开等待室/下线时清掉准备状态。 */
    public void removeReady(UUID id) {
        ready.remove(id);
        ReadyItems.unbind(id, this);
    }

    /** 全部等待玩家是否都已准备（至少一人）。 */
    public boolean allReady() {
        Collection<UUID> waiting = host.waitingPlayers();
        if (waiting.isEmpty()) {
            return false;
        }
        return waiting.stream().allMatch(ready::contains);
    }

    public int readyCount() {
        return ready.size();
    }

    public boolean isReady(UUID id) {
        return ready.contains(id);
    }

    /** 只保留还在等待室里的人的准备状态，并解绑已离开的玩家。 */
    private void pruneReady() {
        Collection<UUID> waiting = new ArrayList<>(host.waitingPlayers());
        ready.retainAll(waiting);
        ReadyItems.retain(this, waiting);
    }
}
