package com.bridge.command;

import com.bridge.BridgePlugin;
import com.bridge.Config;
import com.bridge.model.Arena;
import com.bridge.model.Cuboid;
import com.bridge.model.GameTeam;
import com.bridge.util.Items;
import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 地图配置模式(/bridge admin setup)：像起床的 ArenaSetup 插件一样，
 * 给管理员一套"点击即配置"的道具，道具的材质/名字/槽位都在 config.yml 的 setup.items 里配置。
 */
public class SetupService implements Listener {

    private static final long CLICK_COOLDOWN_MS = 250L;

    private final BridgePlugin plugin;
    private final Map<UUID, Session> sessions = new HashMap<UUID, Session>();
    private final Map<UUID, Location> pos1 = new HashMap<UUID, Location>();
    private final Map<UUID, Location> pos2 = new HashMap<UUID, Location>();
    private final Map<UUID, Long> lastClick = new HashMap<UUID, Long>();

    public SetupService(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    private static final class Session {
        private Arena arena;
        private GameTeam team = GameTeam.RED;
        private ItemStack[] inventory;
        private ItemStack[] armor;
        private int heldSlot = -1;
    }

    /** 队伍设置菜单(27 格)：出生点 / 基地保护区 / 传送门 / 游戏场地 / 保护区 + 切换队伍。 */
    public static final class TeamMenuHolder implements InventoryHolder {
        private final UUID owner;
        private final GameTeam team;

        private TeamMenuHolder(UUID owner, GameTeam team) {
            this.owner = owner;
            this.team = team;
        }

        public UUID owner() {
            return owner;
        }

        public GameTeam team() {
            return team;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    // ------------------------------------------------------------------ 状态

    public boolean active(Player player) {
        return player != null && sessions.containsKey(player.getUniqueId());
    }

    public Arena arena(Player player) {
        Session session = player == null ? null : sessions.get(player.getUniqueId());
        return session == null ? null : session.arena;
    }

    public GameTeam team(Player player) {
        Session session = player == null ? null : sessions.get(player.getUniqueId());
        return session == null ? null : session.team;
    }

    /** 记录选区点(1 或 2)，供 setbase/setportal/setfield/setprotect 使用。 */
    public void mark(Player player, int pos, Location location) {
        if (player == null || location == null) {
            return;
        }
        if (pos == 1) {
            pos1.put(player.getUniqueId(), location);
        } else {
            pos2.put(player.getUniqueId(), location);
        }
        plugin.lang().send(player, "admin.pos-set", "pos", pos, "loc", describe(location));
    }

    public Location point(Player player, int pos) {
        return player == null ? null : (pos == 1 ? pos1.get(player.getUniqueId()) : pos2.get(player.getUniqueId()));
    }

    public Cuboid selection(Player player) {
        if (player == null) {
            return null;
        }
        Location a = pos1.get(player.getUniqueId());
        Location b = pos2.get(player.getUniqueId());
        if (a == null || b == null) {
            return null;
        }
        return Cuboid.of(a, b);
    }

    // ------------------------------------------------------------------ 进入 / 退出

    /** 进入(或刷新)配置模式；arena 可为 null(稍后 select)。 */
    public void start(Player player, Arena arena) {
        if (player == null) {
            return;
        }
        if (arena != null && !player.getWorld().getName().equals(arena.worldName())) {
            plugin.lang().send(player, "admin.no-arena-world");
            return;
        }
        Session session = sessions.get(player.getUniqueId());
        if (session != null) {
            if (arena != null) {
                session.arena = arena;
            }
            giveItems(player);
            plugin.lang().send(player, "admin.setup-enter", "arena", session.arena == null ? "-" : session.arena.id());
            return;
        }
        if (plugin.games().inMatch(player)) {
            plugin.lang().send(player, "admin.in-match");
            return;
        }
        session = new Session();
        session.arena = arena;
        PlayerInventory inventory = player.getInventory();
        session.inventory = inventory.getContents();
        session.armor = inventory.getArmorContents();
        session.heldSlot = inventory.getHeldItemSlot();
        sessions.put(player.getUniqueId(), session);
        giveItems(player);
        plugin.lang().send(player, "admin.setup-enter", "arena", arena == null ? "-" : arena.id());
    }

    public void stop(Player player) {
        if (player == null) {
            return;
        }
        Session session = sessions.remove(player.getUniqueId());
        lastClick.remove(player.getUniqueId());
        pos1.remove(player.getUniqueId());
        pos2.remove(player.getUniqueId());
        if (session == null) {
            plugin.lang().send(player, "admin.setup-inactive");
            return;
        }
        restore(player, session);
        plugin.lang().send(player, "admin.setup-exit");
    }

    /** 插件关闭 / reload 时恢复所有在线管理员的物品栏。 */
    public void shutdown() {
        for (UUID id : new ArrayList<UUID>(sessions.keySet())) {
            Player player = Bukkit.getPlayer(id);
            Session session = sessions.get(id);
            if (player != null && session != null) {
                restore(player, session);
            }
        }
        sessions.clear();
        pos1.clear();
        pos2.clear();
        lastClick.clear();
    }

    private void restore(Player player, Session session) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(new ItemStack[4]);
        if (session.inventory != null) {
            inventory.setContents(session.inventory);
        }
        if (session.armor != null) {
            inventory.setArmorContents(session.armor);
        }
        if (session.heldSlot >= 0 && session.heldSlot <= 8) {
            inventory.setHeldItemSlot(session.heldSlot);
        }
        player.updateInventory();
    }

    // ------------------------------------------------------------------ 道具

    public void giveItems(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(new ItemStack[4]);
        for (Config.SetupItem def : plugin.config().setupItems.values()) {
            if (def.slot < 0 || def.slot >= inventory.getSize()) {
                continue;
            }
            inventory.setItem(def.slot, render(def, session.team));
        }
        player.updateInventory();
    }

    private ItemStack render(Config.SetupItem def, GameTeam team) {
        Material material = def.material;
        short data = def.data;
        if ("team-menu".equals(def.key)) {
            material = Material.WOOL;
            data = team.wool(1).getDurability();
        }
        ItemStack stack = new ItemStack(material, 1, data);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.color(team(def.name, team)));
            List<String> lore = new ArrayList<String>();
            for (String line : def.lore) {
                lore.add(Text.color(team(line, team)));
            }
            meta.setLore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static String team(String text, GameTeam team) {
        return text == null ? "" : text.replace("{team}", team.colored());
    }

    private GameTeam teamOf(Player player) {
        GameTeam team = team(player);
        return team == null ? GameTeam.RED : team;
    }

    /** 判断手里的物品是不是某个配置道具，返回道具 key(不是则 null)。 */
    private String keyOf(ItemStack item, GameTeam team) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        String name = Items.name(item);
        if (name == null) {
            return null;
        }
        String plain = Text.strip(name);
        for (Config.SetupItem def : plugin.config().setupItems.values()) {
            if (def.material != item.getType()) {
                continue;
            }
            if (plain.equals(Text.strip(Text.color(team(def.name, team))))) {
                return def.key;
            }
        }
        return null;
    }

    public boolean isSetupItem(ItemStack item) {
        return keyOf(item, GameTeam.RED) != null || keyOf(item, GameTeam.BLUE) != null || isLegacyWand(item);
    }

    /** 兼容 /bridge admin wand 发的旧选区工具。 */
    private boolean isLegacyWand(ItemStack item) {
        if (item == null || item.getType() != Material.BLAZE_ROD) {
            return false;
        }
        String name = Items.name(item);
        return name != null && Text.strip(name).contains("选区");
    }

    // ------------------------------------------------------------------ 点击处理

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!player.hasPermission("bridge.admin")) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            return;
        }
        ItemStack item = event.getItem();
        String key = keyOf(item, teamOf(player));
        if (key == null && isLegacyWand(item)) {
            key = "wand";
        }
        if (key == null) {
            return;
        }
        if (!active(player) && !"wand".equals(key)) {
            return;
        }
        event.setCancelled(true);
        if ("wand".equals(key)) {
            // 烈焰棒选点：直接取玩家当前站的位置，不需要点方块
            if (event.getAction() == Action.LEFT_CLICK_AIR || event.getAction() == Action.LEFT_CLICK_BLOCK) {
                mark(player, 1, player.getLocation());
            } else if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                mark(player, 2, player.getLocation());
            }
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastClick.get(player.getUniqueId());
        if (last != null && now - last < CLICK_COOLDOWN_MS) {
            return;
        }
        lastClick.put(player.getUniqueId(), now);
        use(player, key);
    }

    private void use(Player player, String key) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if ("waiting-spawn".equals(key)) {
            command(player, "setwait");
        } else if ("team-menu".equals(key)) {
            openTeamMenu(player);
        } else if ("save".equals(key)) {
            command(player, "save");
        } else if ("exit".equals(key)) {
            stop(player);
        }
    }

    /** 复用 /bridge admin 的现有子命令，保证道具和手动命令行为完全一致。 */
    private void command(Player player, String sub, String... args) {
        StringBuilder builder = new StringBuilder("bridge admin ").append(sub);
        for (String arg : args) {
            builder.append(' ').append(arg);
        }
        Bukkit.dispatchCommand(player, builder.toString());
    }

    // ------------------------------------------------------------------ 队伍设置菜单

    private void openTeamMenu(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        Arena arena = session.arena;
        Arena.TeamData data = arena == null ? null : arena.team(session.team);
        Inventory inventory = Bukkit.createInventory(new TeamMenuHolder(player.getUniqueId(), session.team), 27,
                Text.color("&8战桥 &7- &f队伍设置 &7- " + session.team.colored()));

        inventory.setItem(3, menuItem(Material.WOOL, (short) 14, "&c红队", session.team == GameTeam.RED,
                "&7点击: 配置红队", "&7下面的选项都作用于当前队伍"));
        inventory.setItem(5, menuItem(Material.WOOL, (short) 11, "&9蓝队", session.team == GameTeam.BLUE,
                "&7点击: 配置蓝队", "&7下面的选项都作用于当前队伍"));

        inventory.setItem(10, menuItem(Material.GLOWSTONE, (short) 0, "&a队伍出生点", false,
                "&7在脚下添加一个出生点",
                "&7可以多次点击添加多个",
                "&7当前: &f" + (data == null ? "?" : data.spawns.size()) + " 个"));
        inventory.setItem(11, menuItem(Material.GOLD_BLOCK, (short) 0, "&6基地保护区", false,
                "&7用选区设为基地范围",
                "&7区内任何玩家都不能放方块",
                "&7当前: &f" + (data != null && data.base != null ? "已设置" : "未设置")));
        inventory.setItem(12, menuItem(Material.ENDER_PORTAL_FRAME, (short) 0, "&5队伍传送门", false,
                "&7用选区设为传送门范围",
                "&7对手走进去会得一分",
                "&7自己走进去回到己方出生点",
                "&7当前: &f" + (data != null && data.portal != null ? "已设置" : "未设置")));
        inventory.setItem(13, menuItem(Material.SANDSTONE, (short) 0, "&f游戏场地", false,
                "&7用选区设为整张地图的游戏场地",
                "&7场地内可以自由建造",
                "&7游戏结束后会清空场地",
                "&7当前: &f" + (arena != null && arena.field() != null ? "已设置" : "未设置")));
        inventory.setItem(14, menuItem(Material.GLASS, (short) 0, "&b保护区", false,
                "&7用选区添加保护区",
                "&7保护区内的方块不会被破坏",
                "&7当前: &f" + (data == null ? "?" : data.protect.size()) + " 个"));

        inventory.setItem(22, menuItem(Material.BARRIER, (short) 0, "&c关闭", false, "&7回到配置模式"));
        player.openInventory(inventory);
    }

    private void clickTeamMenu(Player player, TeamMenuHolder holder, int slot) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || !holder.owner().equals(player.getUniqueId())) {
            return;
        }
        if (slot == 3 || slot == 5) {
            session.team = slot == 3 ? GameTeam.RED : GameTeam.BLUE;
            giveItems(player);
            player.closeInventory();
            plugin.lang().send(player, "admin.setup-team", "team", session.team.colored());
            // 下一 tick 再开菜单，避免部分客户端关背包/开背包同 tick 出错
            Bukkit.getScheduler().runTask(plugin, new Runnable() {
                @Override
                public void run() {
                    if (player.isOnline() && active(player)) {
                        openTeamMenu(player);
                    }
                }
            });
            return;
        }
        if (slot == 22) {
            player.closeInventory();
            return;
        }
        String sub = null;
        boolean teamSpecific = true;
        if (slot == 10) {
            sub = "setspawn";
        } else if (slot == 11) {
            sub = "setbase";
        } else if (slot == 12) {
            sub = "setportal";
        } else if (slot == 13) {
            // 游戏场地是整张地图共用的，不需要队伍参数
            sub = "setfield";
            teamSpecific = false;
        } else if (slot == 14) {
            sub = "setprotect";
        }
        if (sub == null) {
            return;
        }
        player.closeInventory();
        command(player, sub, teamSpecific ? new String[]{session.team.name()} : new String[0]);
    }

    private static ItemStack menuItem(Material material, short data, String name, boolean selected, String... lore) {
        ItemStack stack = new ItemStack(material, 1, data);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.color(name + (selected ? " &a(当前队伍)" : "")));
            List<String> lines = new ArrayList<String>();
            for (String line : lore) {
                lines.add(Text.color(line));
            }
            meta.setLore(lines);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    // ------------------------------------------------------------------ 保护

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent event) {
        if (isSetupItem(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (isSetupItem(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof TeamMenuHolder) {
            event.setCancelled(true);
            clickTeamMenu(player, (TeamMenuHolder) holder, event.getRawSlot());
            return;
        }
        if (!active(player)) {
            return;
        }
        if (isSetupItem(event.getCurrentItem()) || isSetupItem(event.getCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player && active((Player) event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player && active((Player) event.getEntity())) {
            event.setCancelled(true);
            ((Player) event.getEntity()).setFoodLevel(20);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Session session = sessions.remove(event.getPlayer().getUniqueId());
        lastClick.remove(event.getPlayer().getUniqueId());
        pos1.remove(event.getPlayer().getUniqueId());
        pos2.remove(event.getPlayer().getUniqueId());
        if (session != null) {
            restore(event.getPlayer(), session);
        }
    }

    /** 离开地图世界(例如回大厅)自动退出配置模式并恢复物品栏。
     *  LOWEST 保证在大厅传送逻辑(会清空物品栏并发放大厅道具)之前执行。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        Arena arena = arena(player);
        if (arena != null && !player.getWorld().getName().equals(arena.worldName())) {
            stop(player);
        }
    }

    private static String describe(Location location) {
        return location.getWorld().getName() + " " + location.getBlockX() + "," + location.getBlockY() + ","
                + location.getBlockZ();
    }
}
