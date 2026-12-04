package com.bridge.game;

import com.bridge.BridgePlugin;
import com.bridge.model.GameTeam;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 默认套装：铁剑 + 皮革甲(按队伍染色) + 弓 + 金苹果 + 搭桥镐 + 无限搭桥方块。
 * <p>
 * 搭桥方块按队伍区分：红队红方块、蓝队蓝方块（1.8 用染色粘土 STAINED_CLAY 14/11 模拟混凝土）。
 * 方块“无限”：每次放下自动补满。
 */
public class Kit {

    public static final int SLOT_SWORD = 0;
    public static final int SLOT_BOW = 1;
    public static final int SLOT_APPLE = 2;
    public static final int SLOT_PICKAXE = 3;
    public static final int SLOT_BLOCKS = 4;
    private static final int MAX_STACK = 64;

    private final BridgePlugin plugin;
    private Material sword = Material.IRON_SWORD;
    private Material helmet = Material.LEATHER_HELMET;
    private Material chestplate = Material.LEATHER_CHESTPLATE;
    private Material leggings = Material.LEATHER_LEGGINGS;
    private Material boots = Material.LEATHER_BOOTS;
    private Material pickaxe = Material.DIAMOND_PICKAXE;
    private Material bow = Material.BOW;
    private Material redBlock = Material.STAINED_CLAY;
    private short redData = 14;
    private Material blueBlock = Material.STAINED_CLAY;
    private short blueData = 11;
    /** 固定只带 1 根箭：射出去以后等冷却结束再补 1 根。 */
    private static final int ARROW_AMOUNT = 1;
    private int arrowRefillSeconds = 3;
    /** 玩家射箭后的补箭时间点(毫秒时间戳)。 */
    private final Map<UUID, Long> arrowReadyAt = new HashMap<UUID, Long>();
    private int apples = 2;
    private int blockAmount = 64;
    private boolean infiniteBlocks = true;
    private final Set<Material> allowedPlace = EnumSet.noneOf(Material.class);

    public Kit(BridgePlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        allowedPlace.clear();
        FileConfiguration config = plugin.config().raw() == null
                ? new org.bukkit.configuration.file.YamlConfiguration()
                : plugin.config().raw();

        sword = material(config.getString("kit.sword", "IRON_SWORD"), Material.IRON_SWORD);
        helmet = material(config.getString("kit.helmet", "LEATHER_HELMET"), Material.LEATHER_HELMET);
        chestplate = material(config.getString("kit.chestplate", "LEATHER_CHESTPLATE"), Material.LEATHER_CHESTPLATE);
        leggings = material(config.getString("kit.leggings", "LEATHER_LEGGINGS"), Material.LEATHER_LEGGINGS);
        boots = material(config.getString("kit.boots", "LEATHER_BOOTS"), Material.LEATHER_BOOTS);
        pickaxe = material(config.getString("kit.pickaxe", "DIAMOND_PICKAXE"), Material.DIAMOND_PICKAXE);
        bow = material(config.getString("kit.bow", "BOW"), Material.BOW);

        redBlock = blockMaterial(config.getString("kit.blocks.red.material", "STAINED_CLAY"), Material.STAINED_CLAY);
        redData = (short) Math.max(0, Math.min(15, config.getInt("kit.blocks.red.data", 14)));
        blueBlock = blockMaterial(config.getString("kit.blocks.blue.material", "STAINED_CLAY"), Material.STAINED_CLAY);
        blueData = (short) Math.max(0, Math.min(15, config.getInt("kit.blocks.blue.data", 11)));

        apples = Math.max(0, config.getInt("kit.golden-apple", 2));
        blockAmount = Math.max(1, Math.min(MAX_STACK, config.getInt("kit.blocks.amount", 64)));
        arrowRefillSeconds = Math.max(1, Math.min(30, config.getInt("kit.arrow-refill-seconds", 3)));
        infiniteBlocks = config.getBoolean("kit.blocks.infinite", true);

        List<String> names = config.getStringList("kit.allowed-place");
        for (String name : names) {
            Material material = Material.matchMaterial(name);
            if (material != null && material.isBlock()) {
                allowedPlace.add(material);
            }
        }
        // 搭桥方块本身永远允许（两种队伍颜色都允许，实际放置时再按队伍校验颜色）
        allowedPlace.add(redBlock);
        allowedPlace.add(blueBlock);
        if (allowedPlace.isEmpty()) {
            plugin.getLogger().warning("kit.allowed-place 为空，已默认允许红/蓝队伍方块。");
            allowedPlace.add(Material.STAINED_CLAY);
        }
    }

    private static Material material(String name, Material fallback) {
        Material material = name == null ? null : Material.matchMaterial(name);
        return material == null ? fallback : material;
    }

    private static Material blockMaterial(String name, Material fallback) {
        Material material = material(name, fallback);
        return material.isBlock() ? material : fallback;
    }

    public Material blocksMaterial(GameTeam team) {
        return team == GameTeam.BLUE ? blueBlock : redBlock;
    }

    public short blocksData(GameTeam team) {
        return team == GameTeam.BLUE ? blueData : redData;
    }

    /** 队伍方块物品(带队伍颜色的名字)。 */
    public ItemStack blockItem(GameTeam team) {
        ItemStack stack = new ItemStack(blocksMaterial(team), blockAmount, blocksData(team));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(com.bridge.util.Text.color(team == GameTeam.BLUE ? "&9蓝队方块" : "&c红队方块"));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** 队伍方块描述(启动日志用)。 */
    public String blocksDescription() {
        return "红=" + redBlock.name() + ":" + redData + " 蓝=" + blueBlock.name() + ":" + blueData;
    }

    /** 重新发一套装备(清空背包与盔甲)。位置用玩家自己保存的布局。盔甲若为皮革会自动染成队伍颜色。 */
    public void give(Player player, GameTeam team) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(null);
        int[] slots = plugin.layouts().get(player.getUniqueId());
        inventory.setItem(slots[KitLayouts.SWORD], named(sword, 1, "&f战士之剑"));
        inventory.setItem(slots[KitLayouts.BOW], named(bow, 1, "&f破军之弓"));
        inventory.setItem(slots[KitLayouts.APPLE], new ItemStack(Material.GOLDEN_APPLE, Math.max(1, apples)));
        inventory.setItem(slots[KitLayouts.PICKAXE], named(pickaxe, 1, "&b搭桥镐"));
        // 三组队伍方块都在套装布局里，可以像其他部件一样在 /bridge kit 里摆放。
        inventory.setItem(slots[KitLayouts.BLOCKS], blockItem(team));
        inventory.setItem(slots[KitLayouts.BLOCKS2], blockItem(team));
        inventory.setItem(slots[KitLayouts.BLOCKS3], blockItem(team));
        if (ARROW_AMOUNT > 0) {
            inventory.setItem(slots[KitLayouts.ARROWS], new ItemStack(Material.ARROW, ARROW_AMOUNT));
        }
        // 重新发套装 = 满箭状态，清掉正在进行的补箭冷却。
        arrowReadyAt.remove(player.getUniqueId());
        ItemStack[] armor = new ItemStack[]{
                dye(named(boots, 1, null), team),
                dye(named(leggings, 1, null), team),
                dye(named(chestplate, 1, null), team),
                dye(named(helmet, 1, null), team)
        };
        inventory.setArmorContents(armor);
    }

    /** 补箭冷却秒数(配置 kit.arrow-refill-seconds)。 */
    public int arrowRefillSeconds() {
        return arrowRefillSeconds;
    }

    /** 射出一根箭：清空背包里所有箭，并开始补箭冷却。 */
    public void onArrowShoot(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack != null && stack.getType() == Material.ARROW) {
                inventory.setItem(i, null);
            }
        }
        arrowReadyAt.put(player.getUniqueId(), System.currentTimeMillis() + arrowRefillSeconds * 1000L);
    }

    /** 每 5 tick 调一次：冷却到点的玩家补回 1 根箭。 */
    public void tickArrows() {
        if (arrowReadyAt.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> iterator = arrowReadyAt.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue() > now) {
                continue;
            }
            Player player = Bukkit.getPlayer(entry.getKey());
            Match match = player == null ? null : plugin.games().matchOf(player);
            iterator.remove();
            if (player == null || !player.isOnline() || match == null || match.state() != Match.State.PLAYING) {
                continue;
            }
            if (!hasArrow(player)) {
                player.getInventory().addItem(new ItemStack(Material.ARROW, ARROW_AMOUNT));
            }
        }
    }

    /** 距离下一根箭补好还有几秒(0 = 没有在冷却或已到点)。 */
    public int secondsUntilArrow(Player player) {
        Long readyAt = arrowReadyAt.get(player.getUniqueId());
        if (readyAt == null) {
            return 0;
        }
        long remain = readyAt.longValue() - System.currentTimeMillis();
        return remain <= 0L ? 0 : (int) Math.ceil(remain / 1000.0);
    }

    public boolean hasArrow(Player player) {
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack != null && stack.getType() == Material.ARROW && stack.getAmount() > 0) {
                return true;
            }
        }
        return false;
    }

    public void clearArrowCooldown(UUID uuid) {
        arrowReadyAt.remove(uuid);
    }

    /** 皮革盔甲按队伍染色；不是皮革材质就原样返回(方便管理员换成锁链甲/铁甲)。 */
    private static ItemStack dye(ItemStack stack, GameTeam team) {
        ItemMeta meta = stack.getItemMeta();
        if (!(meta instanceof LeatherArmorMeta)) {
            return stack;
        }
        LeatherArmorMeta leather = (LeatherArmorMeta) meta;
        leather.setColor(team.leatherColor());
        stack.setItemMeta(leather);
        return stack;
    }

    /** 放下方块后补满。 */
    public void refill(Player player, GameTeam team) {
        if (!infiniteBlocks) {
            return;
        }
        Material material = blocksMaterial(team);
        short data = blocksData(team);
        boolean found = false;
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (stack == null || stack.getType() != material || stack.getDurability() != data) {
                continue;
            }
            found = true;
            if (stack.getAmount() < blockAmount) {
                stack.setAmount(blockAmount);
                player.getInventory().setItem(i, stack);
            }
        }
        if (!found) {
            int slot = plugin.layouts().get(player.getUniqueId())[KitLayouts.BLOCKS];
            player.getInventory().setItem(slot, blockItem(team));
        }
    }

    /** 编辑器里显示的套装物品(名字用于识别，别随便改)。 */
    public ItemStack editorItem(String key, GameTeam team) {
        int index = KitLayouts.indexOf(key);
        if (index == KitLayouts.SWORD) {
            return named(sword, 1, "&f战士之剑");
        }
        if (index == KitLayouts.BOW) {
            return named(bow, 1, "&f破军之弓");
        }
        if (index == KitLayouts.APPLE) {
            return new ItemStack(Material.GOLDEN_APPLE, Math.max(1, apples));
        }
        if (index == KitLayouts.PICKAXE) {
            return named(pickaxe, 1, "&b搭桥镐");
        }
        if (index == KitLayouts.BLOCKS || index == KitLayouts.BLOCKS2 || index == KitLayouts.BLOCKS3) {
            String label = index == KitLayouts.BLOCKS ? "队伍方块"
                    : (index == KitLayouts.BLOCKS2 ? "队伍方块 II" : "队伍方块 III");
            ItemStack stack = new ItemStack(blocksMaterial(team), blockAmount, blocksData(team));
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(com.bridge.util.Text.color("&e" + label));
                meta.setLore(java.util.Collections.singletonList(
                        com.bridge.util.Text.color("&7开局自动换成本队颜色")));
                stack.setItemMeta(meta);
            }
            return stack;
        }
        if (index == KitLayouts.ARROWS) {
            return named(Material.ARROW, ARROW_AMOUNT, "&f箭");
        }
        return null;
    }

    /** 识别编辑器里的物品属于哪一件；不认识返回 null。 */
    public String editorKey(ItemStack stack) {
        String name = com.bridge.util.Items.name(stack);
        if (name != null) {
            String plain = com.bridge.util.Text.strip(name);
            if ("战士之剑".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.SWORD];
            }
            if ("破军之弓".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.BOW];
            }
            if ("搭桥镐".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.PICKAXE];
            }
            if ("队伍方块".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.BLOCKS];
            }
            if ("队伍方块 II".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.BLOCKS2];
            }
            if ("队伍方块 III".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.BLOCKS3];
            }
            if ("箭".equals(plain)) {
                return KitLayouts.KEYS[KitLayouts.ARROWS];
            }
        }
        if (stack != null && stack.getType() == Material.GOLDEN_APPLE) {
            return KitLayouts.KEYS[KitLayouts.APPLE];
        }
        return null;
    }

    /**
     * 该队伍能否在这个方块位置放置。
     * 本队颜色永远可以；对方颜色永远不行；其余按 kit.allowed-place。
     */
    public boolean canPlace(Block block, GameTeam team) {
        Material type = block.getType();
        short data = block.getData();
        if (team != null) {
            if (type == blocksMaterial(team) && data == blocksData(team)) {
                return true;
            }
            if (type == blocksMaterial(team.other()) && data == blocksData(team.other())) {
                return false;
            }
        }
        return allowedPlace.contains(type);
    }

    private static ItemStack named(Material material, int amount, String name) {
        ItemStack stack = new ItemStack(material, Math.max(1, amount));
        if (name != null) {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(com.bridge.util.Text.color(name));
                stack.setItemMeta(meta);
            }
        }
        return stack;
    }

    /** 允许放置的方块列表(调试用)。 */
    public List<String> allowedNames() {
        List<String> names = new ArrayList<String>();
        for (Material material : allowedPlace) {
            names.add(material.name());
        }
        return names;
    }
}
