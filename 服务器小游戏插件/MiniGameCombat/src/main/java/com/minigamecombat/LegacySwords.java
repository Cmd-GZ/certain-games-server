package com.minigamecombat;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BlocksAttacks;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.blocksattacks.DamageReduction;
import io.papermc.paper.datacomponent.item.blocksattacks.ItemDamageFunction;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** 只在旧版对局里给普通剑临时添加右键格挡。尊重其他游戏自定义的使用行为。 */
final class LegacySwords {
    private final NamespacedKey marker;
    private final Consumable animation = Consumable.consumable()
            .animation(ItemUseAnimation.BLOCK).consumeSeconds(3600).hasConsumeParticles(false).build();
    private final BlocksAttacks blocking = BlocksAttacks.blocksAttacks()
            .blockDelaySeconds(0).disableCooldownScale(0)
            .addDamageReduction(DamageReduction.damageReduction().horizontalBlockingAngle(180)
                    .base(-0.5F).factor(0.5F).build())
            .itemDamage(ItemDamageFunction.itemDamageFunction().base(0).factor(0).build()).build();

    LegacySwords(Plugin plugin) {
        marker = new NamespacedKey(plugin, "temporary-blocking");
    }

    static boolean supported(Material type) {
        return switch (type) {
            case WOODEN_SWORD, GOLDEN_SWORD, STONE_SWORD, IRON_SWORD, DIAMOND_SWORD -> true;
            default -> false;
        };
    }

    boolean marked(ItemStack item) {
        return item != null && !item.isEmpty() && item.getPersistentDataContainer().has(marker);
    }

    void prepare(ItemStack sword) {
        if (!supported(sword.getType()) || sword.hasData(DataComponentTypes.CONSUMABLE)
                || sword.hasData(DataComponentTypes.BLOCKS_ATTACKS)
                || sword.isDataOverridden(DataComponentTypes.CONSUMABLE)
                || sword.isDataOverridden(DataComponentTypes.BLOCKS_ATTACKS)) {
            return;
        }
        sword.editPersistentDataContainer(data -> data.set(marker, PersistentDataType.BYTE, (byte) 1));
        sword.setData(DataComponentTypes.CONSUMABLE, animation);
        sword.setData(DataComponentTypes.BLOCKS_ATTACKS, blocking);
    }

    void restore(ItemStack item) {
        if (marked(item)) {
            item.resetData(DataComponentTypes.CONSUMABLE);
            item.resetData(DataComponentTypes.BLOCKS_ATTACKS);
            item.editPersistentDataContainer(data -> data.remove(marker));
        }
    }

    void restoreInventory(Player player) {
        if (marked(player.getActiveItem())) {
            player.clearActiveItem();
        }
        for (ItemStack item : player.getInventory().getContents()) {
            restore(item);
        }
        restore(player.getItemOnCursor());
    }
}
