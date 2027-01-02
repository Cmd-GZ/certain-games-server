package com.minigamecombat;

import com.destroystokyo.paper.event.player.PlayerUseUnknownEntityEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.hub.api.CombatRule;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.session.SessionState;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.function.Function;

/** 只在管理员指定的同一局内临时旁听，不改变伤害、取消状态或无敌帧。 */
final class CombatTrace implements CommandExecutor, Listener {
    private final JavaPlugin plugin;
    private final Function<Player, GameSession> active;
    private GameSession session;
    private CommandSender operator;
    private Direction ab, ba;
    private long deadline;

    CombatTrace(JavaPlugin plugin, Function<Player, GameSession> active) {
        this.plugin = plugin;
        this.active = active;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !(sender instanceof Player p && p.isOp())) {
            sender.sendMessage("仅限 OP 和控制台使用。");
            return true;
        }
        if (args.length == 1 && "stop".equalsIgnoreCase(args[0])) {
            stop("手动停止");
            sender.sendMessage("战斗诊断已关闭。");
            return true;
        }
        if (args.length < 2 || args.length > 3 || args.length == 3 && !args[2].matches("[1-9]|[1-5][0-9]|60")) {
            return false;
        }
        Player a = Bukkit.getPlayerExact(args[0]), b = Bukkit.getPlayerExact(args[1]);
        if (a == null || b == null || a == b) {
            sender.sendMessage("请选择两名不同的在线玩家。");
            return true;
        }
        GameSession game = PlayerSessions.sessionOf(a.getUniqueId());
        if (game == null || game != PlayerSessions.sessionOf(b.getUniqueId())
                || game.state() != SessionState.RUNNING || game.combatRule() != CombatRule.LEGACY_1_8) {
            sender.sendMessage("两人需要在同一个已开局的 legacy-1.8 对局中。");
            return true;
        }
        int seconds = args.length == 3 ? Integer.parseInt(args[2]) : 20;
        stop("管理员切换对象");
        operator = sender;
        session = game;
        ab = new Direction(a, b);
        ba = new Direction(b, a);
        deadline = System.nanoTime() + seconds * 1_000_000_000L;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        report("开始 " + game.gameKey() + "/" + game.roomId() + " " + a.getName() + " ↔ "
                + b.getName() + "，" + seconds + " 秒。详细记录见服务端日志。");
        return true;
    }

    private void report(String message) {
        plugin.getLogger().info("[战斗诊断] " + message);
        if (operator instanceof Player p && p.isOnline() && p.isOp()) {
            p.sendMessage("[战斗诊断] " + message);
        }
    }

    void stop(String reason) {
        if (session == null) {
            return;
        }
        HandlerList.unregisterAll(this);
        ab.finish();
        ba.finish();
        report(reason + "，" + ab.summary());
        report(ba.summary());
        ab = ba = null;
        session = null;
        operator = null;
    }

    private Direction direction(Player player) {
        return player == ab.source ? ab : player == ba.source ? ba : null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void tick(ServerTickEndEvent event) {
        ab.finish();
        ba.finish();
        if (!ab.present() || !ba.present() || session.state() != SessionState.RUNNING
                || operator instanceof Player p && (!p.isOnline() || !p.isOp())) {
            stop("离场或结束");
        } else if (System.nanoTime() - deadline >= 0) {
            stop("到时关闭");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void swing(PlayerAnimationEvent event) {
        Direction d = direction(event.getPlayer());
        if (d != null && event.getAnimationType() == PlayerAnimationType.ARM_SWING) {
            d.swings++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void unknown(PlayerUseUnknownEntityEvent event) {
        Direction d = direction(event.getPlayer());
        if (d != null && event.isAttack()) {
            d.unknown++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void pre(PrePlayerAttackEntityEvent event) {
        Direction d = direction(event.getPlayer());
        if (d != null && event.getAttacked() == d.target && ab.present() && ba.present()) {
            d.begin(event);
        }
    }

    private Direction melee(EntityDamageByEntityEvent event) {
        if (event.getCause() != DamageCause.ENTITY_ATTACK || !(event.getDamager() instanceof Player p)) {
            return null;
        }
        Direction d = direction(p);
        return d != null && event.getEntity() == d.target && d.awaitingDamage() ? d : null;
    }

    // RegionEvents 在 LOWEST 裁决，MiniGameCombat 在 HIGH 处理旧版伤害。
    @EventHandler(priority = EventPriority.LOW)
    public void afterGame(EntityDamageByEntityEvent event) {
        Direction d = melee(event);
        if (d != null) {
            d.earlyCancel = event.isCancelled();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterDamage(EntityDamageByEntityEvent event) {
        Direction d = melee(event);
        if (d != null) {
            d.damage = event.isCancelled() ? 0 : event.getFinalDamage();
            d.phase = event.isCancelled() ? (d.earlyCancel ? Phase.EARLY : Phase.LATE) : Phase.PASSED;
            if (event.isCancelled()) {
                d.cancelled++;
            } else if (d.damage > 0) {
                d.accepted++;
            }
        }
    }

    private enum Phase {
        PRE("攻击前取消"), EARLY("早期取消"), LATE("后续取消"), PASSED("伤害事件通过"),
        WINDOW("无伤害事件·处于无敌帧窗口"), MISSING("无伤害事件");

        final String text;

        Phase(String text) {
            this.text = text;
        }
    }

    /** 服务端同步处理一次攻击。到下次出手或 tick 末再观察血量，避免把预测伤害写成实扣。 */
    private final class Direction {
        final Player source, target;
        final String label;
        int swings, unknown, attempts, cancelled, accepted, inWindow, missing;
        boolean earlyCancel;
        double health, damage;
        Phase phase;
        String detail;

        Direction(Player source, Player target) {
            this.source = source;
            this.target = target;
            label = source.getName() + "→" + target.getName();
        }

        boolean awaitingDamage() {
            return phase == Phase.MISSING || phase == Phase.WINDOW;
        }

        boolean present() {
            return source.isOnline() && PlayerSessions.sessionOf(source.getUniqueId()) == session;
        }

        void begin(PrePlayerAttackEntityEvent event) {
            finish();
            attempts++;
            earlyCancel = false;
            health = target.getHealth();
            damage = 0;
            int ticks = target.getNoDamageTicks(), max = target.getMaximumNoDamageTicks();
            // 伤害事件前还有原生检查。仅凭帧数不可断言某一刀一定被它挡住。
            if (event.isCancelled() || !event.willAttack()) {
                phase = Phase.PRE;
                cancelled++;
            } else {
                phase = ticks > max / 2 ? Phase.WINDOW : Phase.MISSING;
            }
            if (attempts <= 60) {
                detail = String.format(Locale.ROOT,
                        "tick=%d %s 主手=%s 使用中=%s 蓄力=%.2f 攻速=%.2f 交互距离=%.2f 参战=%s/%s 目标无敌=%s 帧=%d/%d 上次=%.2f",
                        Bukkit.getCurrentTick(), label, source.getInventory().getItemInMainHand().getType(),
                        source.isHandRaised(), source.getAttackCooldown(), value(Attribute.ATTACK_SPEED),
                        value(Attribute.ENTITY_INTERACTION_RANGE), active.apply(source) == session,
                        active.apply(target) == session, target.isInvulnerable(), ticks, max, target.getLastDamage());
            }
        }

        private double value(Attribute attribute) {
            var instance = source.getAttribute(attribute);
            return instance == null ? Double.NaN : instance.getValue();
        }

        void finish() {
            if (phase == null) {
                return;
            }
            if (awaitingDamage()) {
                missing++;
                if (phase == Phase.WINDOW) {
                    inWindow++;
                }
            }
            if (attempts <= 60) {
                plugin.getLogger().info(String.format(Locale.ROOT,
                        "[战斗诊断] %s %s 事件伤害=%.2f 血量=%.2f→%.2f", detail, phase.text, damage, health, target.getHealth()));
            }
            phase = null;
        }

        String summary() {
            return label + " 主手挥动=" + swings + " 未知目标=" + unknown + " 攻击事件=" + attempts
                    + " 取消=" + cancelled + " 未触发伤害=" + missing + "（其中帧内=" + inWindow + "）通过正伤害=" + accepted;
        }
    }
}
