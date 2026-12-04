package com.bridge.lobby;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.model.Format;
import com.bridge.model.Point;
import com.bridge.util.Items;
import com.bridge.util.Yaml;
import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * 大厅服务：出生点、快捷物品、回大厅逻辑。
 */
public class LobbyService {

    private final BridgePlugin plugin;

    public LobbyService(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        if (plugin.config().hubWorld == null || plugin.config().hubWorld.isEmpty()) {
            return false;
        }
        if (Bukkit.getWorld(plugin.config().hubWorld) == null) {
            return false;
        }
        // 双大厅必须分世界：如果配置成起床大厅所在世界，就视为未配置，避免两个插件抢同一批玩家
        if (plugin.bedwars() != null && plugin.bedwars().available()) {
            String bedwarsLobby = plugin.bedwars().lobbyWorld();
            if (bedwarsLobby != null && !bedwarsLobby.isEmpty()
                    && bedwarsLobby.equalsIgnoreCase(plugin.config().hubWorld)) {
                return false;
            }
        }
        return true;
    }

    public World world() {
        return enabled() ? Bukkit.getWorld(plugin.config().hubWorld) : null;
    }

    public Point spawn() {
        Point spawn = plugin.config().hubSpawn;
        if (spawn != null) {
            return spawn;
        }
        World world = world();
        if (world == null) {
            return null;
        }
        Location location = world.getSpawnLocation();
        return Point.of(location);
    }

    /** 设置大厅出生点（同时写入 config.yml）。 */
    public void setSpawn(Location location) {
        Map<String, Object> spawn = new HashMap<>();
        spawn.put("world", location.getWorld().getName());
        spawn.put("x", location.getX());
        spawn.put("y", location.getY());
        spawn.put("z", location.getZ());
        spawn.put("yaw", (double) location.getYaw());
        spawn.put("pitch", (double) location.getPitch());
        YamlConfiguration config = Yaml.load(plugin.config().file());
        config.set("lobby.spawn", spawn);
        config.set("lobby.world", location.getWorld().getName());
        Yaml.save(config, plugin.config().file());
        plugin.config().load();
    }

    public boolean isInLobbyWorld(Player player) {
        if (!enabled()) {
            return false;
        }
        World world = player.getWorld();
        return world != null && world.getName().equalsIgnoreCase(plugin.config().hubWorld);
    }

    /** 传送到大厅并重置状态。 */
    public void teleport(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        // 先解除比赛归属，否则下面的记分板会被“比赛中不覆盖”的保护挡掉
        plugin.games().forget(player.getUniqueId());
        player.setGameMode(GameMode.ADVENTURE);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0F);
        player.setFireTicks(0);
        player.setFallDistance(0.0F);
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.setItemInHand(null);
        Point spawn = spawn();
        if (spawn != null) {
            spawn.teleport(player);
        }
        giveItems(player);
        plugin.score().apply(player);
        plugin.tab().update(player);
    }

    public void onJoin(Player player) {
        Match match = plugin.games().matchOf(player);
        if (match != null) {
            if (match.onRejoin(player)) {
                return;
            }
            plugin.games().forget(player.getUniqueId());
        }
        // 只有独立运行，或玩家本来就落在战桥大厅世界时才接管。
        // 装了起床战争时，默认大厅由起床负责，战桥不再抢进服玩家。
        if ((!plugin.bedwars().available() && plugin.config().teleportOnJoin) || isInLobbyWorld(player)) {
            teleport(player);
            plugin.lang().send(player, "lobby.welcome");
        } else {
            plugin.score().remove(player);
            plugin.tab().reset(player);
        }
        plugin.npcs().refresh(player);
    }

    public void onQuit(Player player) {
        Match match = plugin.games().matchOf(player);
        if (match != null) {
            match.onDisconnect(player);
        }
        plugin.games().leaveQueueQuiet(player);
        plugin.games().stopSpectatingQuiet(player.getUniqueId());
        plugin.kit().clearArrowCooldown(player.getUniqueId());
        plugin.score().remove(player);
    }

    /** 给玩家发放大厅快捷物品。 */
    public void giveItems(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        int menuSlot = plugin.config().menuSlot;
        int teamSlot = plugin.config().teamSlot;
        int spectateSlot = plugin.config().spectateSlot;
        int leaveSlot = plugin.config().leaveSlot;
        if (menuSlot >= 0 && menuSlot < 36) {
            player.getInventory().setItem(menuSlot, Items.make(Material.PAPER, "&b&l选择模式",
                    "&7右键打开战桥菜单", "&7支持 1v1 / 2v2 / 4v4"));
        }
        if (teamSlot >= 0 && teamSlot < 36) {
            player.getInventory().setItem(teamSlot, Items.make(Material.WOOL, 1, "&e&l选择队伍",
                    "&7选择你偏好的队伍", "&7开局会自动平衡人数"));
        }
        if (spectateSlot >= 0 && spectateSlot < 36) {
            player.getInventory().setItem(spectateSlot, Items.make(Material.COMPASS, "&b&l观战",
                    "&7观看正在进行的对局",
                    "&7点击选择要观战的比赛"));
        }
        if (leaveSlot >= 0 && leaveSlot < 36) {
            player.getInventory().setItem(leaveSlot, Items.make(Material.NETHER_STAR, "&a&l我的战绩",
                    "&7点击查看战绩与排行榜"));
        }
    }

    public boolean isHubItem(ItemStack item) {
        String name = Items.name(item);
        if (name == null) {
            return false;
        }
        String plain = Text.strip(name);
        return plain.equals("选择模式") || plain.equals("选择队伍") || plain.equals("观战")
                || plain.equals("我的战绩");
    }

    public void onItemUse(Player player, ItemStack item) {
        if (item == null) {
            return;
        }
        String name = Text.strip(Items.name(item) == null ? "" : Items.name(item));
        if (name.equals("选择模式")) {
            plugin.menu().open(player);
        } else if (name.equals("选择队伍")) {
            plugin.menu().openTeams(player);
        } else if (name.equals("观战")) {
            plugin.spectateMenu().open(player);
        } else if (name.equals("我的战绩")) {
            player.performCommand("bridge stats");
        }
    }

    public Format queuedFormat(Player player) {
        return plugin.games().queuedFormat(player);
    }
}
