package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.hub.util.Chat;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * 狼人入侵：随机选一名玩家变成狼人，给铁剑和皮革护甲，
 * 永久跳跃提升 II / 生命恢复 I / 速度 I 直到游戏结束。
 * 狼人必须击杀其余所有玩家并活到最后才算获胜（见 DisasterManager#endGame）。
 */
public class WerewolfDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("werewolf", "狼人入侵", 8, 5);

    private static final int BUFF_TICKS = 20 * 3600;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        Player wolf = ctx.randomAlive();
        if (wolf == null) {
            return;
        }
        ctx.arena().setWerewolf(wolf.getUniqueId());
        wolf.getInventory().addItem(new ItemStack(Material.IRON_SWORD));
        wolf.getInventory().setHelmet(new ItemStack(Material.LEATHER_HELMET));
        wolf.getInventory().setChestplate(new ItemStack(Material.LEATHER_CHESTPLATE));
        wolf.getInventory().setLeggings(new ItemStack(Material.LEATHER_LEGGINGS));
        wolf.getInventory().setBoots(new ItemStack(Material.LEATHER_BOOTS));
        apply(wolf, PotionEffectType.JUMP_BOOST, 1);
        apply(wolf, PotionEffectType.REGENERATION, 0);
        apply(wolf, PotionEffectType.SPEED, 0);
        ctx.announce("&4&l狼人入侵 &7——&c" + wolf.getName()
                + " &7变成了狼人，击杀所有人才能获胜！");
        for (Player player : ctx.alive()) {
            if (player.equals(wolf)) {
                Chat.title(player, "&4&l你是狼人", "&7击杀其余所有玩家", 1);
            } else {
                Chat.title(player, "&4&l狼人入侵", "&7" + wolf.getName() + " 变成了狼人", 1);
            }
        }
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 效果在 start 里一次给足，这里不用每秒处理
    }

    @Override
    public void stop(DisasterContext ctx) {
        // 狼人 buff 要保留到游戏结束，结束时不做任何还原
    }

    private void apply(Player player, PotionEffectType type, int amplifier) {
        player.addPotionEffect(new PotionEffect(type, BUFF_TICKS, amplifier, true, false, false));
    }
}
