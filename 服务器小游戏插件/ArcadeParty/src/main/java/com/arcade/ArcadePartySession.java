package com.arcade;

import com.hub.session.EndReason;
import com.hub.session.GameSession;

/**
 * 一个街机房间对应一个父会话。单项和多轮派对都以当前小游戏作为子会话，
 * 由父会话保留玩家归属并统一收场。仅多轮派对执行轮间切换和领奖台流程。
 */
final class ArcadePartySession extends GameSession {

    /** 会话 key（{@code /hub doctor} 的 [对局] 段用它显示，如 {@code {arcade=1}}）。 */
    public static final String KEY = "arcade";

    private final ArcadePartyManager manager;
    private final Party party;

    ArcadePartySession(ArcadePartyManager manager, Party party) {
        // arenaName 用派对的场地名（"主场地"），和 HubAPI 上报的场地保持一致
        super(KEY, ArcadePartyManager.ARENA);
        this.manager = manager;
        this.party = party;
        enterWaiting();   // 一创建就进等待室（protected 只能自己调）
    }

    /**
     * 开始派对（WAITING → RUNNING）。
     *
     * <p>{@code enterRunning()} 在框架里是 {@code protected}，只有会话自己能动自己的状态（I5），
     * 所以在这里开一个小口子给 manager 用。
     */
    void start() {
        enterRunning();
    }

    /** 进入 RUNNING 之前调一次；起计时器/传送仍由 manager 的原流程做（本轮行为零变化）。 */
    @Override
    protected void onStart() {
        // 见类注释
    }

    /** 收场：把控制权交回 manager 的唯一收场逻辑，由框架保证只执行一次。 */
    @Override
    protected void onPlayerQuit(org.bukkit.entity.Player player) {
        manager.handleQuit(party, player);
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.endSession(party, reason);
    }
}
