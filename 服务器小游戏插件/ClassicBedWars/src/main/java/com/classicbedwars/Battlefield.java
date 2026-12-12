package com.classicbedwars;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Villager;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 局内场地的唯一可写方块集合以及商店、物品和效果。实例世界由房间引擎销毁。 */
final class Battlefield {
    private record Merchant(Villager villager, boolean upgrades) {}
    private final BedMatch match;
    private final World world;
    private final Generators generators;
    private final Deployables specials;
    private final Map<UUID, Merchant> merchants = new HashMap<>();
    private final List<Entity> decor = new ArrayList<>();
    private final Set<Block> placed = new HashSet<>();
    private final Set<Block> water = new HashSet<>();

    Battlefield(BedMatch match) {
        this.match = match;
        world = match.arena.world();
        generators = new Generators(match);
        specials = new Deployables(match, this);
    }

    void open() {
        world.getWorldBorder().setCenter(0, 0);
        world.getWorldBorder().setSize(300);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        world.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.TNT_EXPLODES, true);
        world.setStorm(false);
        for (Team t : match.teams) {
            t.base.forge().forEach(this::pin);
            if (t.participating) {
                pin(t.base.bed());
                t.bedLabel = Generators.label(t.base.bed().clone().add(0.5, 1.0, 0.5),
                        t.side.title() + " &f的床");
                merchant(t.base.shop(), false);
                merchant(t.base.upgrade(), true);
            }
        }
        match.arena.diamonds().forEach(this::pin);
        match.arena.emeralds().forEach(this::pin);
        generators.open();
        // 换代时掉落的旧版悬空装饰只补外观，不引入火焰更新或可拾取资源。
        for (Arena.Decoration d : match.arena.decorations()) {
            pin(d.point());
            if (d.point().getBlock().isEmpty()) {
                decor.add(world.spawn(d.point(), BlockDisplay.class, e -> {
                    e.setBlock(d.material().createBlockData());
                    e.setPersistent(false);
                }));
            }
        }
    }

    private void pin(Location point) {
        world.addPluginChunkTicket(point.getBlockX() >> 4, point.getBlockZ() >> 4, match.plugin);
    }

    private void merchant(Location point, boolean upgrades) {
        pin(point);
        Villager npc = world.spawn(point, Villager.class, v -> {
            v.setAI(false);
            v.setGravity(false);
            v.setSilent(true);
            v.setInvulnerable(true);
            v.setAdult();
            v.setCollidable(false);
            v.setPersistent(false);
            v.setRemoveWhenFarAway(false);
            v.setProfession(upgrades ? Villager.Profession.ARMORER : Villager.Profession.WEAPONSMITH);
            v.customName(Chat.color(upgrades ? "&b&l团队升级 &e右键" : "&a&l物品商店 &e右键"));
            v.setCustomNameVisible(true);
        });
        merchants.put(npc.getUniqueId(), new Merchant(npc, upgrades));
    }

    void close() {
        generators.close();
        specials.close();
        for (Team t : match.teams) {
            if (t.bedLabel != null) {
                t.bedLabel.remove();
            }
        }
        merchants.values().forEach(m -> m.villager().remove());
        merchants.clear();
        decor.forEach(Entity::remove);
        decor.clear();
        world.removePluginChunkTickets(match.plugin);
        placed.clear();
        water.clear();
    }

    void produce() { generators.produce(); }
    void promote(Rules.Phase phase) { generators.promote(phase); }
    void dragons() { specials.dragons(); }
    void tick() { specials.tick(); }
    boolean knows(Projectile p) { return specials.knows(p); }
    void forgetLife(Fighter f) { specials.forgetLife(f); }
    Fighter owner(Entity e) { return specials.owner(e); }
    boolean explosiveDamage(EntityDamageByEntityEvent hit, Fighter source, Fighter target) {
        return specials.explosiveDamage(hit, source, target);
    }

    boolean isShop(Entity entity) {
        return merchants.containsKey(entity.getUniqueId());
    }

    boolean nearShop(Player p) {
        return p.getWorld() == world && merchants.values().stream()
                .anyMatch(m -> m.villager().isValid() && m.villager().getLocation().distanceSquared(p.getLocation()) <= 36);
    }

    private void trade(PlayerInteractEntityEvent event) {
        event.setCancelled(true);
        Merchant npc = merchants.get(event.getRightClicked().getUniqueId());
        Player p = event.getPlayer();
        if (npc == null || event.getHand() != EquipmentSlot.HAND || !match.fighting(p)
                || npc.villager().getLocation().distanceSquared(p.getLocation()) > 36) {
            return;
        }
        if (npc.upgrades()) {
            ShopMenu.upgrades(match, match.fighter(p), p, false);
        } else {
            ShopMenu.shop(match, match.fighter(p), p, Product.Page.QUICK);
        }
    }

    void damageEntity(EntityDamageEvent event) {
        if (!match.running() || !specials.damageable(event)) {
            event.setCancelled(true);
        }
    }

    private static boolean building(Material type) {
        return Tag.WOOL.isTagged(type) || type.name().endsWith("_TERRACOTTA") || switch (type) {
            case OAK_PLANKS, LADDER, GLASS, END_STONE, OBSIDIAN, SPONGE, WET_SPONGE -> true;
            default -> false;
        };
    }

    void place(BlockPlaceEvent event, Fighter f) {
        Block block = event.getBlockPlaced();
        Material type = block.getType();
        if (!match.arena.buildable(block) || !building(type) && type != Material.TNT && type != Material.CHEST) {
            event.setCancelled(true);
            Chat.actionBar(event.getPlayer(), "&c不能在这里放置方块");
        }
    }

    void placed(BlockPlaceEvent event, Fighter f) {
        Block block = event.getBlockPlaced();
        water.remove(block);
        switch (block.getType()) {
            case TNT -> {
                block.setType(Material.AIR, false);
                specials.tnt(block, f, event.getPlayer());
            }
            case CHEST -> {
                BlockFace direction = event.getPlayer().getFacing();
                block.setType(Material.AIR, false);
                specials.tower(block, direction, f);
            }
            default -> placed.add(block);
        }
    }

    void breakBlock(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!placed.contains(block) || !building(block.getType())) {
            event.setCancelled(true);
            return;
        }
        if (block.getType() == Material.GLASS || block.getType() == Material.WET_SPONGE) {
            event.setDropItems(false);
        }
    }

    void broken(Block block) {
        placed.remove(block);
        water.remove(block);
    }

    boolean built(Block b) {
        return placed.contains(b);
    }

    boolean build(Block block, Material type) {
        if (!block.isEmpty() || !match.arena.buildable(block)) {
            return false;
        }
        block.setType(type, false);
        placed.add(block);
        water.remove(block);
        return true;
    }

    void interact(PlayerInteractEvent event, Fighter f) {
        Player p = event.getPlayer();
        Block b = event.getClickedBlock();
        if (event.getAction() == org.bukkit.event.block.Action.PHYSICAL) {
            event.setCancelled(true);
            return;
        }
        if (!event.getAction().isRightClick()) {
            return;
        }
        Material held = event.getItem() == null ? Material.AIR : event.getItem().getType();
        if (b != null && !p.isSneaking() && (b.getType() == Material.CHEST || b.getType() == Material.ENDER_CHEST)) {
            if (b.getType() == Material.ENDER_CHEST) {
                event.setCancelled(true);
                p.openInventory(f.vault);
                return;
            }
            for (Team base : match.teams) {
                if (base != f.team && base.base.island(b.getLocation()) && match.size(base) > 0) {
                    event.setCancelled(true);
                    Chat.send(p, "&c该队伍尚未被淘汰，无法打开他们的箱子。");
                    break;
                }
            }
            return;
        }
        if (b != null && (b.getType().isInteractable() || Tag.BEDS.isTagged(b.getType()))) {
            // 可在床、容器等方块旁搭建，禁止打开原版界面、睡觉及改变地图机关。
            event.setUseInteractedBlock(Event.Result.DENY);
        }
        if (held == Material.FIRE_CHARGE || held == Material.IRON_GOLEM_SPAWN_EGG) {
            event.setCancelled(true);
            specials.use(event, f, held);
        } else if (held.name().endsWith("_AXE") || held == Material.SHEARS) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
        }
    }

    void refreshLater(Player p) {
        match.later(() -> {
            if (p.isOnline() && match.fighting(p)) {
                match.gear.refreshSwords(p, match.fighter(p));
            }
        });
    }

    private void click(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !match.fighting(p)) {
            e.setCancelled(true);
            return;
        }
        var top = e.getView().getTopInventory();
        boolean playerView = top.getType() == InventoryType.CRAFTING;
        boolean inTop = e.getClickedInventory() == top;
        ItemStack current = e.getCurrentItem();
        ItemStack hotbar = e.getHotbarButton() < 0 ? null : p.getInventory().getItem(e.getHotbarButton());
        if (e.getSlotType() == InventoryType.SlotType.ARMOR || playerView && inTop
                || inTop && (Gear.bound(e.getCursor()) || Gear.bound(hotbar))
                || Gear.bound(current) && (e.isShiftClick() || e.getClick().isKeyboardClick()
                && e.getAction() != InventoryAction.HOTBAR_SWAP)
                || e.getClickedInventory() == null && Gear.bound(e.getCursor())) {
            e.setCancelled(true);
            return;
        }
        if (current != null && Gear.swordType(current.getType()) || Gear.swordType(e.getCursor().getType())
                || hotbar != null && Gear.swordType(hotbar.getType())) {
            match.later(() -> {
                if (p.isOnline() && match.fighting(p) && !Gear.swordType(p.getItemOnCursor().getType())) {
                    match.gear.refreshSwords(p, match.fighter(p));
                }
            });
        }
    }

    private void drag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !match.fighting(p)) {
            e.setCancelled(true);
            return;
        }
        var top = e.getView().getTopInventory();
        if (e.getRawSlots().stream().anyMatch(s -> top.getType() == InventoryType.CRAFTING ? s < 9
                : Gear.bound(e.getOldCursor()) && s < top.getSize())) {
            e.setCancelled(true);
        }
    }

    private void consume(PlayerItemConsumeEvent event) {
        Player p = event.getPlayer();
        if (!match.fighting(p)) {
            event.setCancelled(true);
            return;
        }
        if (event.getItem().getType() == Material.MILK_BUCKET) {
            event.setCancelled(true);
            p.getInventory().setItemInMainHand(ItemStack.empty());
            match.fighter(p).milkUntil = match.tick() + 600;
            Chat.send(p, "&a你将在 30 秒内免疫陷阱。");
        } else if (event.getItem().getType() == Material.POTION) {
            event.setReplacement(ItemStack.empty());
        }
    }

    void handle(Event event) {
        switch (event) {
            case PlayerInteractEntityEvent e -> trade(e);
            case InventoryClickEvent e -> click(e);
            case InventoryDragEvent e -> drag(e);
            case EntityPickupItemEvent e -> {
                if (!(e.getEntity() instanceof Player p) || !match.fighting(p)) {
                    e.setCancelled(true);
                } else if (Gear.swordType(e.getItem().getItemStack().getType())) {
                    refreshLater(p);
                }
            }
            case PlayerItemConsumeEvent e -> consume(e);
            case PlayerBucketEmptyEvent e -> {
                if (!match.fighting(e.getPlayer()) || e.getBucket() != Material.WATER_BUCKET
                        || !match.arena.buildable(e.getBlock()) || !e.getBlock().isEmpty()) {
                    e.setCancelled(true);
                } else {
                    water.add(e.getBlock());
                    placed.remove(e.getBlock());
                }
            }
            case PlayerBucketFillEvent e -> {
                if (!match.fighting(e.getPlayer()) || !water.remove(e.getBlock())) {
                    e.setCancelled(true);
                }
            }
            case BlockFromToEvent e -> {
                if (e.getBlock().getType() == Material.WATER
                        && (!match.arena.buildable(e.getToBlock()) || !e.getToBlock().isEmpty()
                        && !placed.contains(e.getToBlock()) && e.getToBlock().getType() != Material.WATER)) {
                    e.setCancelled(true);
                }
            }
            case BlockBurnEvent e -> e.setCancelled(true);
            case BlockIgniteEvent e -> e.setCancelled(true);
            case HangingBreakEvent e -> e.setCancelled(true);
            case BlockExplodeEvent e -> e.blockList().clear();
            case EntityChangeBlockEvent e -> e.setCancelled(true);
            default -> specials.handle(event);
        }
    }

    void effects(Player p, Fighter f) {
        if (p.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            f.hidden = true;
            mask(p, f, true);
        } else if (f.hidden) {
            reveal(p, f);
        }
        for (Team t : match.teams) {
            if (!t.participating || !t.base.island(p.getLocation())) {
                continue;
            }
            if (t == f.team) {
                if (t.level(Team.Upgrade.HEAL) > 0 && !p.hasPotionEffect(PotionEffectType.REGENERATION)) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 60, 0, true, false));
                }
            } else if (!t.traps.isEmpty() && match.tick() >= t.trapCooldown && match.tick() >= f.milkUntil
                    && match.size(t) > 0) {
                trigger(t, p, f);
            }
        }
    }

    private void trigger(Team base, Player intruder, Fighter f) {
        Team.Trap trap = base.traps.removeFirst();
        base.trapCooldown = match.tick() + 600;
        Chat.send(intruder, "&c你触发了 " + base.side.title() + " &c的" + trap.title + "！");
        switch (trap) {
            case BLIND -> {
                intruder.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 100, 0));
                intruder.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 0));
            }
            case FATIGUE -> intruder.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 300, 0));
            case COUNTER -> {
                for (Player p : match.online()) {
                    if (match.fighting(p) && match.fighter(p).team == base && base.base.island(p.getLocation())) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 300, 1));
                    }
                }
            }
            case ALARM -> reveal(intruder, f);
        }
        for (Player p : match.online()) {
            if (match.fighter(p).team == base) {
                String warning = trap == Team.Trap.ALARM ? f.title() + " &c入侵了你的基地" : "&c有敌人入侵你的基地";
                Chat.title(p, "&c&l" + trap.title + "已触发！", warning, 3);
                p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1F, 0.5F);
            }
        }
    }

    void reveal(Player p, Fighter f) {
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        mask(p, f, false);
        f.hidden = false;
    }

    private void mask(Player owner, Fighter f, boolean hidden) {
        Map<EquipmentSlot, ItemStack> equipment = new java.util.EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            equipment.put(slot, hidden ? ItemStack.empty() : owner.getInventory().getItem(slot));
        }
        for (Player viewer : match.online()) {
            if (match.fighter(viewer).team != f.team && match.fighting(viewer)) {
                viewer.sendEquipmentChange(owner, equipment);
            }
        }
    }
}
