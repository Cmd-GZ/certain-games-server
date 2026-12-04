package com.lobbytoys;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * 钢琴输入：
 * <ul>
 *   <li>快捷栏 1-8 = C4 Do ~ C5 Do；弹完 PianoManager 会把指针强制切到第 9 格，用来连按；</li>
 *   <li>第 9 格是复位槽，不发声；</li>
 *   <li>W/S/A/D 走 {@link PlayerInputEvent}（坐在椅子上也能收到输入状态）。</li>
 * </ul>
 */
public final class PianoListener implements Listener {

    private final PianoManager piano;

    public PianoListener(PianoManager piano) {
        this.piano = piano;
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent event) {
        if (!piano.isEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        if (PianoMenu.isOpen(player)) {
            return;
        }
        if (piano.pianoSeat(player) == null) {
            return;
        }
        int slot = event.getNewSlot();
        if (slot >= 0 && slot <= 7) {
            piano.play(player, slot);
            // Paper 的 handleSetCarriedItem 是“先发 PlayerItemHeldEvent、后 setSelectedSlot(新槽位)”，
            // 所以在事件里直接 setHeldItemSlot 会被覆盖。取消事件后服务端会把指针纠正回当前槽位（第 9 格），
            // 这样下一次按同一个数字键仍然是指针变化，可以连按。
            event.setCancelled(true);
            if (player.getInventory().getHeldItemSlot() != PianoManager.RESET_SLOT) {
                player.getInventory().setHeldItemSlot(PianoManager.RESET_SLOT);
            }
        }
        // slot 8 = 第 9 格（复位槽），不发音
    }

    @EventHandler
    public void onInput(PlayerInputEvent event) {
        piano.onInput(event.getPlayer(), event.getInput());
    }

    /** 兜底：椅子被拆/被 evict 时不一定走 ChairListener 的起身路径，这里也恢复背包。 */
    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (event.getEntity() instanceof Player player) {
            piano.onStand(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        piano.onQuit(event.getPlayer());
    }
}
