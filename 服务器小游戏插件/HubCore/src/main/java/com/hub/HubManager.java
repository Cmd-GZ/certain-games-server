package com.hub;

import com.hub.api.ArenaStatus;
import com.hub.api.ArcadeBridge;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.api.HubService;
import com.hub.game.GameInfo;
import com.hub.gui.RoomGui;
import com.hub.menu.MenuLayout;
import com.hub.room.RoomManager;
import com.hub.util.Chat;
import com.hub.util.ReadyItems;
import com.hub.util.Titles;
import com.hub.voice.VoiceChat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** 大厅、菜单、游戏注册、tab 管理。同时也是公共库 HubAPI 的服务实现（HubService）。 */
public class HubManager implements HubService {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final HubCorePlugin plugin;
    /** 玩家 -> (游戏, 状态)。没有记录的玩家视为在大厅。 */
    private final Map<UUID, PlayerGame> gameMap = new LinkedHashMap<>();
    /** 玩家 -> tab 名字颜色覆盖（legacy 色号，如 "c"/"9"），小游戏插件按队伍染色用。 */
    private final Map<UUID, String> tabNameColor = new LinkedHashMap<>();
    /** TAB 式固定格子（4 列 × 20 行 + 假条目）。 */
    private final TabLayout tabLayout;
    /** 头部/底部动画（`tab.animations`），键是名字，文本里用 {anim:名字} 引用。 */
    private final Map<String, Animation> animations = new LinkedHashMap<>();
    /** 最近一次 refreshTab 生成的头部文字（动画任务只重发它）。 */
    private String headerBase;

    private static final class Animation {
        final int interval;
        final List<String> frames;
        int tick;
        int frame;

        Animation(int interval, List<String> frames) {
            this.interval = interval;
            this.frames = frames;
        }

        String current() {
            return frames.get(frame % frames.size());
        }
    }

    public HubManager(HubCorePlugin plugin) {
        this.plugin = plugin;
        this.tabLayout = new TabLayout(plugin);
        reloadTabAnimations();
    }

    public TabLayout getTabLayout() {
        return tabLayout;
    }

    /** 玩家进服后把 tab 格子补给他。 */
    public void sendTabLayout(Player player) {
        tabLayout.sendTo(player);
    }

    /** 运行时登记一个游戏（一般不需要：启动时会自动扫描带接入标记的插件）。 */
    @Override
    public void registerGame(String id, String displayName, String icon, String color) {
        char c = (color == null || color.isEmpty()) ? 0 : color.charAt(0);
        plugin.getRegistry().register(new GameInfo(id, displayName, icon, c));
    }

    /** 一名玩家当前所处的游戏与状态。 */
    public record PlayerGame(String game, GameState state) {
    }

    // ---------- 大厅 ----------

    public Location getLobby() {
        String world = plugin.getConfig().getString("lobby.world", "world");
        var w = Bukkit.getWorld(world);
        if (w == null) {
            return null;
        }
        double x = plugin.getConfig().getDouble("lobby.x", 0.5);
        double y = plugin.getConfig().getDouble("lobby.y", 64);
        double z = plugin.getConfig().getDouble("lobby.z", 0.5);
        float yaw = (float) plugin.getConfig().getDouble("lobby.yaw", 0);
        float pitch = (float) plugin.getConfig().getDouble("lobby.pitch", 0);
        return new Location(w, x, y, z, yaw, pitch);
    }

    /** 把当前位置设为大厅。 */
    public void setLobby(Player p) {
        Location loc = p.getLocation();
        plugin.getConfig().set("lobby.world", loc.getWorld().getName());
        plugin.getConfig().set("lobby.x", loc.getX());
        plugin.getConfig().set("lobby.y", loc.getY());
        plugin.getConfig().set("lobby.z", loc.getZ());
        plugin.getConfig().set("lobby.yaw", loc.getYaw());
        plugin.getConfig().set("lobby.pitch", loc.getPitch());
        plugin.saveConfig();
    }

    /** 传送大厅并给菜单道具。传回主城即视为回到大厅，同时清除游戏状态（保证与游戏分区分开）。 */
    public void teleportToLobby(Player p) {
        // 先取消尚未完成的异步进房/建房请求，防止区块加载或模板复制完成后把刚回城的玩家又拉回房间
        RoomActions.cancelPendingJoin(p.getUniqueId());
        RoomGui.cancelPendingCreate(p.getUniqueId());
        stopSpectating(p.getUniqueId()); // 回大厅 = 结束观战
        HubAPI.notifyLobbyHandlers(p); // 先让各游戏插件把玩家踢出自身游戏状态（有防递归保护）
        // **兜底**：不管各游戏有没有在 leave() 里摘会话，回主城必须把玩家从归属链上摘干净。
        // 真实 bug：LuckPillar 之类只接了 session.join 没接 session.leave，
        // 玩家用床退出后会话仍挂着他 → 之后点任何别的游戏都被 I1 拒绝
        // （表现为"你正在 luckypillar 的等待中"，重进服务器也无效，只能重启服务器）。
        com.hub.session.PlayerSessions.quitToLobby(p);
        com.hub.room.RoomContext.clearPlayer(p.getUniqueId());
        clearGame(p.getUniqueId());
        // 先关掉局内的容器，让光标上的物品在清背包前归还。
        p.closeInventory();
        Location lobby = getLobby();
        if (lobby != null) {
            p.teleport(lobby);
        }
        giveMenuItem(p);
        p.setGameMode(GameMode.SURVIVAL); // 一律回生存：防止淘汰/对局遗留的观战或创造模式在重连后"无敌/穿墙"（断线回主城的兜底）
        p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
        p.setAbsorptionAmount(0);
        p.setHealth(p.getMaxHealth());
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setVelocity(new org.bukkit.util.Vector());
        // 隐身/发光是写进玩家数据的实体标志：小游戏里 setInvisible(true) 后玩家掉线，
        // 重连会原样恢复，光清药水效果摘不掉。回大厅时一律清掉。
        p.setInvisible(false);
        p.setGlowing(false);
        // 回到主城：重新接入公共语音组（玩家可以自己退组，之后不会强制拉回）
        VoiceChat.joinHub(p.getUniqueId());
    }

    public Material getMenuItemMaterial() {
        try {
            return Material.valueOf(plugin.getConfig().getString("menu-item", "COMPASS").toUpperCase());
        } catch (IllegalArgumentException ex) {
            return Material.COMPASS;
        }
    }

    /** 给玩家菜单道具（不重复给）。带 PDC 标记，避免和别的指南针（比如杀手的追踪指南针）混淆。 */
    public void giveMenuItem(Player p) {
        p.getInventory().clear();
        p.getInventory().setHelmet(null);
        p.getInventory().setChestplate(null);
        p.getInventory().setLeggings(null);
        p.getInventory().setBoots(null);
        Material mat = getMenuItemMaterial();
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // 名字固定由这里写死（不读配置）：菜单道具每次发放都重刷，OP 改名不会生效也不会留旧名字。
            meta.displayName(Chat.noItalic(LEGACY.deserialize("&e小游戏菜单 &7(右键打开)")));
            meta.getPersistentDataContainer().set(MENU_ITEM_KEY, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        // 菜单道具固定放在配置的格子（默认 4）；那一格被游戏入口占用时自动顺延到空槽，
        // 以免把 OP 摆的菜单物品顶掉，也免得玩家永远拿不到菜单道具。
        p.getInventory().setItem(menuItemSlot(p.getInventory()), item);
    }

    /**
     * 菜单道具该放哪一格：配置的槽位（默认 4）空着就固定放那儿；
     * 那一格被 OP 摆的菜单物品占住时就近找空槽，免得顶掉菜单入口或玩家拿不到指南针。
     */
    private int menuItemSlot(org.bukkit.inventory.PlayerInventory inv) {
        int preferred = plugin.getMenuLayout().menuItemSlot();
        if (isEmpty(inv.getItem(preferred))) {
            return preferred;
        }
        for (int d = 1; d < 9; d++) {
            int right = preferred + d;
            if (right < 9 && isEmpty(inv.getItem(right))) {
                return right;
            }
            int left = preferred - d;
            if (left >= 0 && isEmpty(inv.getItem(left))) {
                return left;
            }
        }
        return preferred;
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir();
    }

    /** 判断物品是否是主城菜单道具（带标记）。 */
    public boolean isMenuItem(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(MENU_ITEM_KEY, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    // ---------- 回主城道具 ----------

    // 注意：命名空间保留 "gamehub" —— 这个 key 已经写进了各插件 kit 存档里的物品数据
    // （例如 DuelArena/SkyPit 的 config.yml 有 "gamehub:hub-item"），改名会让旧道具失效。
    private static final org.bukkit.NamespacedKey HUB_ITEM_KEY = new org.bukkit.NamespacedKey("gamehub", "hub-item");
    /** 主城菜单道具的标记（只有主城发出来的那个才会开菜单）。 */
    private static final org.bukkit.NamespacedKey MENU_ITEM_KEY = new org.bukkit.NamespacedKey("gamehub", "menu-item");

    /** 给玩家"回主城"道具：右键 = 退出所有游戏并回主城（放空槽，背包满则放主手）。 */
    public void giveHubItem(Player p) {
        ItemStack item = new ItemStack(Material.CLOCK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(LEGACY.deserialize("&a回主城 &7(右键使用)")));
            List<Component> lore = new ArrayList<>();
            lore.add(LEGACY.deserialize("&7右键退出所有游戏并返回主城"));
            meta.lore(lore);
            meta.getPersistentDataContainer().set(HUB_ITEM_KEY, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        var left = p.getInventory().addItem(item);
        if (!left.isEmpty()) {
            p.getInventory().setItemInMainHand(item);
        }
        p.sendMessage(LEGACY.deserialize("&a已获得回主城道具（右键使用）。"));
    }

    /** 判断物品是否为"回主城"道具（带 PDC 标记，防玩家做同名物品误触发）。 */
    public boolean isHubItem(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(HUB_ITEM_KEY, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    // ---------- 观战 ----------

    /** 正在观战的玩家 -> 被观战的游戏显示名。 */
    private final Map<UUID, String> spectating = new LinkedHashMap<>();
    /** 正在观战的玩家 -> 场地名（空串 = 不分场地）。 */
    private final Map<UUID, String> spectatingArena = new LinkedHashMap<>();
    /** 正在观战的玩家 -> 上一次把他们传送过去的落点（落点变了才重新传）。 */
    private final Map<UUID, Location> lastSpectatorSpot = new LinkedHashMap<>();
    /** 游戏 -> 场地 -> 观战落点（由各游戏通过 HubAPI.setArenaSpectator 上报）；场地名为空串 = 整个游戏共用。 */
    private final Map<String, Map<String, Location>> spectatorSpots = new LinkedHashMap<>();

    /** 可观战的一局：游戏显示名 + 场地名（不分场地的单场游戏场地名为空串）。 */
    private final Map<UUID, String> spectatingRooms = new LinkedHashMap<>();
    private final Map<String, Map<String, Map<String, Location>>> roomSpectatorSpots = new LinkedHashMap<>();

    public record SpectateTarget(String game, String arena, String extra, String roomId) {
    }

    @Override
    public void setArenaSpectator(String game, String arena, Location location) {
        String canon = plugin.getRegistry().canonicalName(game);
        String key = arena == null ? "" : arena;
        String roomId = currentRoomKey();
        if (roomId.isEmpty() && location != null && location.getWorld() != null) {
            var room = RoomManager.room(location.getWorld().getName());
            roomId = room == null ? "" : room.roomId;
        }
        Map<String, Map<String, Location>> byGame = roomId.isEmpty() ? spectatorSpots
                : roomSpectatorSpots.computeIfAbsent(roomId, ignored -> new LinkedHashMap<>());
        Map<String, Location> spots = byGame.computeIfAbsent(canon, ignored -> new LinkedHashMap<>());
        if (location == null || location.getWorld() == null) {
            spots.remove(key);
            return;
        }
        spots.put(key, location.clone());
    }

    @Override
    public boolean isSpectating(UUID id) {
        return spectating.containsKey(id);
    }

    /** 右键末影之眼：列出所有正在进行的一局（有多场地就每个场地一条），点哪个进哪个。 */
    public void openSpectateMenu(Player p) {
        List<SpectateTarget> targets = runningTargets();
        if (targets.isEmpty()) {
            p.sendMessage(LEGACY.deserialize("&7现在没有正在进行的小游戏。"));
            return;
        }
        int rows = Math.min(6, (targets.size() + 8) / 9);
        SpectateHolder holder = new SpectateHolder();
        Inventory inv = Bukkit.createInventory(holder, rows * 9, LEGACY.deserialize("&8观战：选择对局"));
        holder.setInventory(inv);
        int slot = 0;
        for (SpectateTarget target : targets) {
            if (slot >= inv.getSize()) {
                break;
            }
            ItemStack icon = new ItemStack(gameIcon(target.game()));
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                String title = target.arena().isEmpty()
                        ? "&b" + target.game()
                        : "&b" + target.game() + " &7· &f" + target.arena();
                if (target.roomId() != null) {
                    title += " &8[" + target.roomId() + "]";
                }
                meta.displayName(Chat.noItalic(LEGACY.deserialize(title)));
                List<Component> lore = new ArrayList<>();
                if (target.extra() != null && !target.extra().isEmpty()) {
                    lore.add(LEGACY.deserialize("&7" + target.extra()));
                }
                lore.add(LEGACY.deserialize("&a点击进入观战"));
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            holder.bind(slot, target);
            inv.setItem(slot++, icon);
        }
        p.openInventory(inv);
    }

    /**
     * 进入观战：优先用该场地上报的观战落点（`HubAPI.setArenaSpectator`）；
     * 没上报就当老办法——落到该局一位存活玩家头顶 3 格。
     */
    public void spectateGame(Player p, String game, String arena) {
        String canon = plugin.getRegistry().canonicalName(game);
        if (isSpectating(p.getUniqueId())) {
            p.sendMessage(LEGACY.deserialize("&7你已经在观战了，右键 &b末影之眼 &7可以退出。"));
            return;
        }
        if (!isInLobby(p.getUniqueId()) || com.hub.session.PlayerSessions.sessionOf(p.getUniqueId()) != null) {
            p.sendMessage(LEGACY.deserialize("&c你还在游戏里，先退出当前对局才能观战。"));
            return;
        }
        Location spot = spectatorSpot(canon, arena);
        Player follow = spot == null ? findRunningPlayer(canon) : null;
        if (spot == null && follow == null) {
            p.sendMessage(LEGACY.deserialize("&c" + canon
                    + (arena == null || arena.isEmpty() ? "" : "｜" + arena) + " 现在没有正在进行的对局。"));
            return;
        }
        p.closeInventory();
        spectating.put(p.getUniqueId(), canon);
        spectatingArena.put(p.getUniqueId(), arena == null ? "" : arena);
        if (spot != null) {
            p.teleport(spot);
            lastSpectatorSpot.put(p.getUniqueId(), spot.clone());
        } else {
            Location target = follow.getLocation().clone().add(0.0, 3.0, 0.0);
            p.teleport(target);
            lastSpectatorSpot.put(p.getUniqueId(), target);
        }
        p.setFallDistance(0f);
        p.setGameMode(GameMode.SPECTATOR);
        // 旁观模式用不了道具（快捷栏都不显示），退出靠聊天栏的可点按钮或 /hub
        p.getInventory().clear();
        String label = canon + (arena == null || arena.isEmpty() ? "" : "｜" + arena);
        p.sendMessage(LEGACY.deserialize("&b&l观战中：&f" + label
                + "&7 —— 点下面的按钮，或输入 &e/hub&7 返回大厅。"));
        p.sendMessage(exitButton());
        Chat.actionBar(p, "&7观战中：&b" + label + " &7｜ 输入 &e/hub &7或点聊天栏【退出观战】");
    }

    /**
     * **对局进行中直接进房 → 进观战**（2026-11-07 用户口径，取代上游的"观战插件"）。
     *
     * <p>为什么放在框架里：每个游戏自己判断"要不要中途放人进来"必然写歪（TNT 大战就是活例子），
     * 统一规则更简单 —— **房间在对局中，后进来的人只能看**。
     *
     * @return true = 已按观战处理（调用方不要再派发游戏的 join 命令）
     */
    public boolean spectateRoom(Player p, String roomId) {
        var room = com.hub.room.RoomManager.room(roomId);
        if (room == null || !room.acceptingPlayers() || !isInLobby(p.getUniqueId())
                || com.hub.session.PlayerSessions.sessionOf(p.getUniqueId()) != null) {
            return false;
        }
        String key = room.game() == null || room.game().isBlank() ? room.template.key() : room.game();
        String game = plugin.getRegistry().canonicalName(key);
        String label = game + "｜" + roomId;
        p.closeInventory();
        Location spot = spectatorSpot(game, room.arena(), roomId);
        if (spot == null) {
            spot = room.entry() != null ? room.entry()
                    : (room.world == null ? null : room.world.getSpawnLocation());
        }
        if (spot == null || !p.teleport(spot)) {
            return false;
        }
        lastSpectatorSpot.put(p.getUniqueId(), spot);
        spectatingRooms.put(p.getUniqueId(), roomId);
        spectatingArena.put(p.getUniqueId(), room.arena());
        p.setFallDistance(0f);
        p.setGameMode(GameMode.SPECTATOR);
        p.getInventory().clear();
        spectating.put(p.getUniqueId(), game);
        p.sendMessage(LEGACY.deserialize("&b&l房间 " + roomId + " &f正在对局中&7，已进入&b观战模式&7。"));
        p.sendMessage(exitButton());
        Chat.actionBar(p, "&7观战中：&b" + label + " &7｜ 输入 &e/hub &7返回大厅");
        return true;
    }

    /** 聊天栏里那行可点的「退出观战」按钮。 */
    private Component exitButton() {
        return LEGACY.deserialize("&b&l[ 点击这里退出观战 ]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/hub"))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                        LEGACY.deserialize("&7点击返回大厅")));
    }

    /** 兼容旧调用（不指定场地）。 */
    public void spectateGame(Player p, String game) {
        spectateGame(p, game, "");
    }

    public void spectateGame(Player p, SpectateTarget target) {
        if (target.roomId() == null) {
            spectateGame(p, target.game(), target.arena());
        } else {
            var room = RoomManager.room(target.roomId());
            if (room == null || !RoomActions.roomRunning(room.game(), room)) {
                Chat.send(p, "&7你选择的对局已经结束。");
            } else if (isInLobby(p.getUniqueId())) {
                spectateRoom(p, target.roomId());
            }
        }
    }

    /** 场地观战落点：先找该场地，再找整个游戏共用的那个；都没有返回 null。 */
    private Location spectatorSpot(String canonGame, String arena) {
        return spectatorSpot(canonGame, arena, "");
    }

    private Location spectatorSpot(String canonGame, String arena, String roomId) {
        Map<String, Map<String, Location>> byGame = roomId.isEmpty() ? spectatorSpots
                : roomSpectatorSpots.getOrDefault(roomId, Map.of());
        Map<String, Location> spots = byGame.get(canonGame);
        if (spots == null) {
            return null;
        }
        Location loc = arena == null || arena.isEmpty() ? null : spots.get(arena);
        if (loc == null) {
            loc = spots.get("");
        }
        if (loc == null && !roomId.isEmpty() && spots.size() == 1) {
            loc = spots.values().iterator().next();
        }
        return loc == null ? null : loc.clone();
    }

    /** 给其它插件读观战落点用（街机派对切局时把观战点指向当前迷你小游戏）。 */
    @Override
    public Location getArenaSpectator(String game, String arena) {
        return spectatorSpot(plugin.getRegistry().canonicalName(game), arena, currentRoomKey());
    }

    /** 右键末影之眼退出观战：回大厅并重新发道具。 */
    public void exitSpectate(Player p) {
        stopSpectating(p.getUniqueId());
        teleportToLobby(p);
        p.sendMessage(LEGACY.deserialize("&7已退出观战，回到大厅。"));
    }

    /** 每秒检查观战：对局结束就自动送回大厅，顺便在经验条上方提示退出方法。 */
    public void tickSpectate() {
        roomSpectatorSpots.keySet().removeIf(id -> RoomManager.room(id) == null);
        if (spectating.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(spectating.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                stopSpectating(id);
                continue;
            }
            String game = spectating.get(id);
            String roomId = spectatingRooms.getOrDefault(id, "");
            boolean running = roomId.isEmpty() ? isGameRunning(game) : RoomManager.room(roomId) != null;
            if (!running) {
                stopSpectating(id);
                if (p.getGameMode() == GameMode.SPECTATOR) {
                    teleportToLobby(p);
                }
                p.sendMessage(LEGACY.deserialize("&7你观战的对局已结束，已送回大厅。"));
                continue;
            }
            if (p.getGameMode() != GameMode.SPECTATOR) {
                // 被别的插件改了游戏模式：观战没法继续了，直接送回大厅，别把人晾在游戏世界里
                stopSpectating(id);
                teleportToLobby(p);
                p.sendMessage(LEGACY.deserialize("&7观战已结束（游戏模式被改动），已送回大厅。"));
                continue;
            }
            // 观战落点变了（典型：街机派对切到下一个迷你小游戏）→ 跟着传过去
            String arena = spectatingArena.getOrDefault(id, "");
            Location spot = spectatorSpot(game, arena, roomId);
            if (spot != null) {
                Location last = lastSpectatorSpot.get(id);
                if (last == null || last.getWorld() != spot.getWorld() || last.distanceSquared(spot) > 1.0) {
                    p.teleport(spot);
                    p.setFallDistance(0f);
                    lastSpectatorSpot.put(id, spot.clone());
                }
            }
            Chat.actionBar(p, roomId.isEmpty() ? spectateBar(game, arena)
                    : "&7观战中：&b" + game + " &7｜ " + roomId + " ｜ &e/hub &7退出");
        }
    }

    /** 清掉一个玩家的观战状态（不含传送）。 */
    private void stopSpectating(UUID id) {
        spectating.remove(id);
        spectatingArena.remove(id);
        spectatingRooms.remove(id);
        lastSpectatorSpot.remove(id);
    }

    /** 观战动作栏：游戏·场地 + 该场地最新上报的阶段信息 + 场内人数 + 退出提示。 */
    private String spectateBar(String game, String arena) {
        StringBuilder sb = new StringBuilder("&7观战：&b").append(game);
        if (arena != null && !arena.isEmpty()) {
            sb.append("&7·&f").append(arena);
        }
        ArenaInfo info = arena == null || arena.isEmpty() ? null : arenasOf(game).get(arena);
        if (info != null) {
            if (info.extra() != null && !info.extra().isEmpty()) {
                sb.append(" &7｜ &e").append(info.extra());
            }
            sb.append(" &7｜ 场内 &f").append(info.players()).append(" 人");
        } else {
            int count = playingCount(game);
            if (count > 0) {
                sb.append(" &7｜ 场内 &f").append(count).append(" 人");
            }
        }
        sb.append(" &7｜ 输入 &e/hub &7退出");
        return sb.toString();
    }

    /** 该游戏处于「已加入对局」状态的在线玩家数（场地没上报时用）。 */
    private int playingCount(String game) {
        int count = 0;
        for (Map.Entry<UUID, PlayerGame> e : gameMap.entrySet()) {
            PlayerGame pg = e.getValue();
            if (pg == null || pg.state() != GameState.PLAYING) {
                continue;
            }
            if (!game.equals(plugin.getRegistry().canonicalName(pg.game()))) {
                continue;
            }
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && p.isOnline()) {
                count++;
            }
        }
        return count;
    }

    /** 该游戏当前有没有正在进行的对局（菜单红色羊毛的判定口径；没有场地信息的单场游戏看玩家状态）。 */
    public boolean isGameRunning(String game) {
        for (ArenaInfo info : arenasOf(game).values()) {
            if (info != null && info.state() == GameState.PLAYING) {
                return true;
            }
        }
        return hasPlayingPlayer(game);
    }

    /** 所有正在进行的一局（末影之眼列表用；多场地游戏每个场地一条）。 */
    public List<SpectateTarget> runningTargets() {
        List<SpectateTarget> out = new ArrayList<>();
        for (var room : RoomManager.rooms()) {
            if (room.game() != null && RoomActions.roomRunning(room.game(), room)) {
                String game = plugin.getRegistry().canonicalName(room.game());
                String extra = arenasInRoom(game, room.roomId).values().stream()
                        .map(ArenaInfo::extra).filter(java.util.Objects::nonNull).findFirst().orElse(null);
                out.add(new SpectateTarget(game, room.arena(), extra, room.roomId));
            }
        }
        for (GameInfo info : plugin.getRegistry().getGames()) {
            String game = info.displayName();
            boolean listed = false;
            for (Map.Entry<String, ArenaInfo> e : arenasInRoom(game, "").entrySet()) {
                ArenaInfo arena = e.getValue();
                if (arena.state() == GameState.PLAYING) {
                    out.add(new SpectateTarget(game, e.getKey(), arena.extra(), null));
                    listed = true;
                }
            }
            Player runningPlayer = listed ? null : findRunningPlayer(game);
            if (runningPlayer != null && RoomManager.room(runningPlayer.getWorld().getName()) == null) {
                out.add(new SpectateTarget(game, "", null, null));
            }
        }
        return out;
    }

    /** 该游戏有没有处于「已加入对局」状态的在线玩家。 */
    private boolean hasPlayingPlayer(String game) {
        for (Map.Entry<UUID, PlayerGame> e : gameMap.entrySet()) {
            PlayerGame pg = e.getValue();
            if (pg == null || pg.state() != GameState.PLAYING) {
                continue;
            }
            if (!game.equals(plugin.getRegistry().canonicalName(pg.game()))) {
                continue;
            }
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && p.isOnline()) {
                return true;
            }
        }
        return false;
    }

    /** 该游戏正在对局中的一位存活玩家（观战落点）。 */
    private Player findRunningPlayer(String game) {
        for (Map.Entry<UUID, PlayerGame> e : gameMap.entrySet()) {
            PlayerGame pg = e.getValue();
            if (pg == null || pg.state() != GameState.PLAYING) {
                continue;
            }
            if (!game.equals(plugin.getRegistry().canonicalName(pg.game()))) {
                continue;
            }
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && p.isOnline() && !p.isDead()) {
                return p;
            }
        }
        return null;
    }

    /** 游戏图标材质（注册表里存的是字符串，非法值退回末影之眼）。 */
    private Material gameIcon(String game) {
        GameInfo info = plugin.getRegistry().get(game);
        Material mat = info == null ? null : Material.matchMaterial(info.icon());
        return mat == null ? Material.ENDER_EYE : mat;
    }

    /** 观战列表 GUI 的 holder：只记「槽位 -> 目标」，点击时按它分发。 */
    public static final class SpectateHolder implements org.bukkit.inventory.InventoryHolder {
        private final Map<Integer, SpectateTarget> targets = new LinkedHashMap<>();
        private Inventory inventory;

        void bind(int slot, SpectateTarget target) {
            targets.put(slot, target);
        }

        /** 该槽位对应的目标；不是观战图标返回 null。 */
        public SpectateTarget targetAt(int slot) {
            return targets.get(slot);
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    // ---------- 菜单 ----------

    /** 游戏 -> 场地名 -> 场地信息（由各游戏插件通过 HubAPI.setArena 实时上报）。 */
    /**
     * 场地状态：游戏 → 场地 → **房间键** → 状态。
     *
     * <p>为什么多一层（2026-11-05）：以前是"游戏 → 场地 → 状态"，两个房间跑同一张图时
     * **后上报的会覆盖前一个**，中央菜单里那张图的羊毛颜色/人数就乱跳。
     * 现在按 {@code RoomContext.currentRoomId()} 分开存；没有房间上下文（老路径/单机测试）落在 "" 槽。
     */
    private final Map<String, Map<String, Map<String, ArenaInfo>>> arenaInfos = new LinkedHashMap<>();

    /** 某游戏一个场地的最新状态。 */
    public record ArenaInfo(GameState state, int players, String extra) {
    }

    private MenuLayout layout() {
        return plugin.getMenuLayout();
    }

    /** 菜单槽位动作：game/best=加入该游戏人最多的等待中场地；arena=加入指定场地；open=打开场地子菜单；cmd=执行命令。 */
    public record MenuAction(String type, String game, String arena, String command) {
    }

    // ---------- 场地状态（游戏插件上报） ----------

    /** 游戏插件上报场地状态（WAITING=等待中可加入；PLAYING=游戏中）。 */
    public void setArena(String game, String arena, GameState state, int players, String extra) {
        if (game == null || arena == null || state == null) {
            return;
        }
        String canon = plugin.getRegistry().canonicalName(game);
        String roomKey = currentRoomKey();
        arenaInfos.computeIfAbsent(canon, k -> new LinkedHashMap<>())
                .computeIfAbsent(arena, k -> new LinkedHashMap<>())
                .put(roomKey, new ArenaInfo(state, players, extra));
    }

    @Override
    public void forgetRoom(String roomId) {
        roomSpectatorSpots.remove(roomId);
        for (var byArena : arenaInfos.values()) {
            byArena.values().removeIf(byRoom -> {
                byRoom.remove(roomId);
                return byRoom.isEmpty();
            });
        }
        arenaInfos.values().removeIf(Map::isEmpty);
    }

    /** 清除当前房间的场地状态。管理场地时没有房间上下文，清除整张地图的状态。 */
    public void removeArena(String game, String arena) {
        if (game == null || arena == null) {
            return;
        }
        String canon = plugin.getRegistry().canonicalName(game);
        Map<String, Map<String, ArenaInfo>> byArena = arenaInfos.get(canon);
        if (byArena == null) {
            return;
        }
        String roomId = com.hub.room.RoomContext.currentRoomId();
        if (roomId == null) {
            byArena.remove(arena);
        } else {
            Map<String, ArenaInfo> byRoom = byArena.get(arena);
            if (byRoom != null) {
                byRoom.remove(roomId);
                if (byRoom.isEmpty()) {
                    byArena.remove(arena);
                }
            }
        }
    }

    /** 玩家加入某游戏：全服公屏播报（游戏名用注册表里的显示名与颜色）。 */
    @Override
    public void announceJoin(String gameIdOrName, String playerName) {
        announceJoin(gameIdOrName, playerName, null);
    }

    /**
     * 带场地名的加入播报：{@code [游戏][场地] 玩家 加入了游戏}。
     * <p>多场地的游戏（单挑）传场地名，玩家才知道加的是哪个场；场地名为空时与两参数版本完全一致。
     */
    @Override
    public void announceJoin(String gameIdOrName, String playerName, String arenaName) {
        // 街机派对拉人进迷你小游戏时不播"某某加入了游戏"：那不是玩家自己选的游戏，
        // 一局派对会连着刷 3~5 条没有意义的全服播报。
        Player joined = Bukkit.getPlayerExact(playerName);
        if (joined != null && ArcadeBridge.isInRound(joined.getUniqueId())) {
            return;
        }
        GameInfo info = plugin.getRegistry().get(gameIdOrName);
        String name = info == null ? String.valueOf(gameIdOrName) : info.displayName();
        char color = info != null && info.hasColor() ? info.color() : '6';
        String arena = arenaName == null ? "" : arenaName.trim();
        String head = "&8[&" + color + name + "&8]";
        if (!arena.isEmpty()) {
            head += "&8[&e" + arena + "&8]"; // 场地名统一金色，与 kit 里其它场名提示一致
        }
        Component msg = Titles.decorate(LEGACY.deserialize(head + " &e" + playerName + " &7加入了游戏"));
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.sendMessage(msg);
        }
    }

    /**
     * 某游戏的场地表（无则空）。
     * <p>
     * 游戏名先归一化成注册表显示名：场地状态是按显示名（{@code setArena} 里 canonicalName）存的，
     * 而调用方可能传 OP 手写的动作名/别名（如 {@code 单挑PvP}、{@code 决斗}）。
     * 不归一化会返回空表 → 场地子菜单一个物品都没有（表现就是"看不到羊毛"）。
     */
    public Map<String, ArenaInfo> arenasOf(String game) {
        Map<String, Map<String, ArenaInfo>> byArena =
                arenaInfos.get(plugin.getRegistry().canonicalName(game));
        if (byArena == null) {
            return Map.of();
        }
        // 对外仍是"场地名 → 状态"，但每条是**多个房间合成**后的视图（见 aggregate）
        Map<String, ArenaInfo> out = new LinkedHashMap<>();
        byArena.forEach((arena, byRoom) -> {
            ArenaInfo info = aggregate(byRoom);
            if (info != null) {
                out.put(arena, info);
            }
        });
        return out;
    }

    /** 精确到房间的场地视图（两房间同图时用它看各自的真实状态）。 */
    public Map<String, ArenaInfo> arenasInRoom(String game, String roomId) {
        Map<String, Map<String, ArenaInfo>> byArena =
                arenaInfos.get(plugin.getRegistry().canonicalName(game));
        if (byArena == null) {
            return Map.of();
        }
        String key = roomId == null ? "" : roomId;
        Map<String, ArenaInfo> out = new LinkedHashMap<>();
        byArena.forEach((arena, byRoom) -> {
            ArenaInfo info = byRoom.get(key);
            if (info != null) {
                out.put(arena, info);
            }
        });
        return out;
    }

    /** HubAPI 查询入口：返回某游戏全部场地的只读快照（街机派对用来挑空场）。 */
    @Override
    public List<ArenaStatus> arenas(String game) {
        List<ArenaStatus> out = new ArrayList<>();
        String canon = plugin.getRegistry().canonicalName(game);
        Map<String, Location> spots = spectatorSpots.getOrDefault(canon, Map.of());
        for (Map.Entry<String, ArenaInfo> e : arenasOf(game).entrySet()) {
            Location spot = spots.get(e.getKey());
            if (spot == null) {
                spot = spots.get("");
            }
            out.add(new ArenaStatus(e.getKey(), e.getValue().state(), e.getValue().players(), spot));
        }
        return out;
    }

    private ArenaInfo arenaInfo(String game, String arena) {
        Map<String, ArenaInfo> byRoom =
                arenaInfos.getOrDefault(plugin.getRegistry().canonicalName(game), Map.of()).get(arena);
        return byRoom == null ? null : aggregate(byRoom);
    }

    /** 当前房间键（没有上下文时 "" 这一槽）。 */
    private static String currentRoomKey() {
        String id = com.hub.room.RoomContext.currentRoomId();
        return id == null ? "" : id;
    }

    /**
     * 把一个场地的多房间状态合成一条**对外**视图：
     * 状态取"最活跃"的那个（PLAYING &gt; WAITING &gt; 其它），人数求和。
     *
     * <p>为什么要有合成：菜单与派对挑图都按"场地名"看，两房间同图时不该互相覆盖，
     * 也不该凭空少一条 —— 合成后"这张图有人在玩"是真实信息。要精确到某房间用
     * {@link #arenas(String, String)}。
     */
    private static ArenaInfo aggregate(Map<String, ArenaInfo> byRoom) {
        ArenaInfo best = null;
        int players = 0;
        for (ArenaInfo info : byRoom.values()) {
            players += info.players();
            if (best == null || rank(info.state()) > rank(best.state())) {
                best = info;
            }
        }
        return best == null ? null : new ArenaInfo(best.state(), players, best.extra());
    }

    private static int rank(GameState s) {
        if (s == null) {
            return 0;
        }
        return switch (s) {
            case PLAYING -> 3;
            case WAITING -> 2;
            default -> 1;
        };
    }

    /**
     * 打开菜单：主菜单内容由 OP 用 /hub menu edit 摆放（config.yml 的 menu 段）。
     * 玩家点游戏图标时，若该游戏有多个场地就进场地子菜单，只有一个就直接加入。
     */
    public void openMenu(Player p) {
        plugin.getMenuEditor().openMenu(p, MenuLayout.Place.MAIN, null, false);
    }

    /** 打开某游戏的场地子菜单（场地羊毛由实时状态渲染）。 */
    public void openArenaMenu(Player p, String game) {
        if (game == null || game.isEmpty()) {
            return;
        }
        if (openRoomMenu(p, matchRoomGame(game))) {
            return;
        }
        plugin.getMenuEditor().openMenu(p, MenuLayout.Place.SUB, game, false);
    }

    /**
     * 菜单点击（按槽位 + 动作处理，杜绝不同游戏同名场地串游戏）。
     *
     * @param place MAIN=主菜单，SUB=某游戏的场地子菜单
     * @param game  子菜单所属游戏；主菜单传 null
     */
    public void handleMenuClick(Player p, MenuLayout.Place place, String game, int slot) {
        MenuLayout layout = layout();
        // 游戏名先归一化成显示名：场地状态是按显示名存的，动作/子菜单键里可能是 alias 或少了空格
        // （如 单挑PvP / 决斗 -> 单挑 PvP），不归一化会查不到场地而误报"正在游戏中"。
        game = plugin.getRegistry().canonicalName(game);
        if (slot < 0 || slot >= layout.size(place, game)) {
            return;
        }
        if (place == MenuLayout.Place.SUB) {
            MenuLayout.Entry entry = layout.entry(place, game, slot);
            if (entry != null && entry.opOnly() && !p.isOp()) {
                return;
            }
            MenuLayout.SubItem item = layout.subItem(game, String.valueOf(slot));
            String action = item == null ? null : item.action();
            if (action != null && action.startsWith("arena:")) {
                String[] parts = action.substring("arena:".length()).split("\\|", 2);
                if (parts.length == 2) {
                    // 动作里存的游戏名可能是旧写法（alias/少空格），一并归一化
                    joinArena(p, plugin.getRegistry().canonicalName(parts[0]), parts[1]);
                    return;
                }
            }
            // 子菜单不一定是"某游戏的场地列表"：也允许 game/open/cmd/none 动作（迷你小游戏合集用）
            if (action != null) {
                String[] parsed = MenuLayout.parseAction(action);
                if (parsed != null) {
                    switch (parsed[0]) {
                        case "game" -> {
                            clickGame(p, parsed[1]);
                            return;
                        }
                        case "open" -> {
                            p.closeInventory();
                            openArenaMenu(p, parsed[1]);
                            return;
                        }
                        case "cmd" -> {
                            if (parsed[3] != null && !parsed[3].isEmpty()) {
                                p.closeInventory();
                                Bukkit.dispatchCommand(p, parsed[3]);
                            }
                            return;
                        }
                        case "none" -> {
                            return;
                        }
                        default -> {
                        }
                    }
                }
            }
            joinArena(p, game, arenaOfSlot(game, slot));
            return;
        }
        MenuLayout.Entry entry = layout.entry(MenuLayout.Place.MAIN, null, slot);
        if (entry == null || entry.action() == null) {
            return;
        }
        if (entry.opOnly() && !p.isOp()) {
            return;
        }
        String[] parsed = MenuLayout.parseAction(entry.action());
        if (parsed == null) {
            return;
        }
        switch (parsed[0]) {
            case "game" -> clickGame(p, parsed[1]);
            case "spectate" -> {
                p.closeInventory();
                openSpectateMenu(p);
            }
            case "open" -> {
                p.closeInventory();
                openArenaMenu(p, parsed[1]);
            }
            case "arena" -> {
                String arena = parsed[2];
                if (arena == null || arena.isEmpty()) {
                    p.sendMessage(LEGACY.deserialize("&c这个槽位没写场地名，请 OP 用 /hub menu edit 或 /hub menu action 修正。"));
                    return;
                }
                p.closeInventory();
                joinArena(p, plugin.getRegistry().canonicalName(parsed[1]), arena);
            }
            case "cmd" -> {
                if (parsed[3] != null && !parsed[3].isEmpty()) {
                    p.closeInventory();
                    // 直连命令是**上游遗留的逃生口**，重构后游戏一律走房间（`game:` 动作）。
                    // 这里不再偷偷改写玩家意图：命中已房间化的游戏就**拒绝并指路**（R3 失败可见），
                    // 真正的修法是把菜单那格的 action 改成 `game:<显示名>`。
                    String head = parsed[3].split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);
                    if (matchRoomGame(head) != null) {
                        plugin.getLogger().warning("[/hub 菜单] 槽位直连命令 /" + parsed[3]
                                + " 指向已房间化的游戏，已拒绝；请把该槽位的 action 改成 game:<显示名>");
                        p.sendMessage(LEGACY.deserialize("&c这个入口还是旧的直连命令，重构后已不可用。"
                                + "&7请从 &f游戏菜单 &7的对应图标进入（会打开房间列表）。"));
                        return;
                    }
                    Bukkit.dispatchCommand(p, parsed[3]);
                }
            }
            default -> {
                // none：纯装饰
            }
        }
    }

    /**
     * 这个游戏是否已经"房间化"（登记了模板）。
     *
     * <p>返回已登记模板的 gameKey；null = 还没模板，调用方保持旧的静态场地行为。
     * 菜单里是**显示名**（"建筑猜猜乐"），模板登记的是 gameKey（"gtb"），
     * 所以先让注册表把显示名解析成 id，再按 id 匹配。
     */
    private String matchRoomGame(String game) {
        String key = layout().resolveGameKey(game);
        if (key != null) {
            return RoomGui.matchTemplateGame(key);
        }
        var regInfo = plugin.getRegistry().get(game);
        String gameKey = regInfo == null ? game : regInfo.id();
        return RoomGui.matchTemplateGame(gameKey);
    }

    private boolean openRoomMenu(Player p, String gameKey) {
        if (gameKey == null) {
            return false;
        }
        p.closeInventory();
        RoomGui.open(p, gameKey, RoomGui.Mode.ENTRY);
        return true;
    }

    /**
     * 启动审计（R3）：**游戏 key 在四处各写一遍**，天然容易不一致。
     *
     * <p>四处分别是：`maps.yml`（地图/<b>房间归属</b>）、`HubCore/games.yml`（join/start 命令）、
     * `ArcadeParty/config.yml` 的 `games:`（子小游戏名单）、`MiniGameLib/players.yml`（统计键）。
     * 真实踩过：`maps.yml` 写 `digdown` 而其它三处是 `digtobottom` → 没被识别成子游戏；
     * `games.yml` 里 `mm join` 少了 `{arena}` → 命令层就返回"用法"，manager 根本没被调用。
     *
     * <p>这里不自动改写（改写会把"配置错了"藏起来），只**报出来**（R3），让人去修；
     * 将来收敛成"由注册表派生"之后，这个审计就可以删掉。
     */
    public void auditGameKeys() {
        var cfg = gamesCfg().getConfigurationSection("games");
        java.util.Set<String> inMaps = new java.util.LinkedHashSet<>(com.hub.room.GameMaps.games());
        java.util.Set<String> inGames = cfg == null ? java.util.Set.of() : cfg.getKeys(false);

        // ① 有地图但**没有 join 命令** → 造得出房间却进不去（本轮真实踩过一类）
        java.util.List<String> noCmd = new java.util.ArrayList<>();
        for (String key : inMaps) {
            if (!inGames.contains(key)) {
                noCmd.add(key);
            }
        }
        // ② 有 join 命令但**没有地图** → 永远造不出房间
        java.util.List<String> noMap = new java.util.ArrayList<>();
        for (String key : inGames) {
            if (!inMaps.contains(key) && !cfg.getString(key + ".join-command", "").isBlank()) {
                noMap.add(key);
            }
        }
        // ③ 派对的子小游戏名单：没有地图的永远选不到
        java.util.List<String> subNoMap = new java.util.ArrayList<>();
        for (String sub : com.hub.room.PartyGames.all()) {
            if (!inMaps.contains(sub)) {
                subNoMap.add(sub);
            }
        }
        // ④ join 命令里缺 {arena} 的（单场地型正常，只做汇总提示，不逐条刷屏）
        int noArena = 0;
        if (cfg != null) {
            for (String key : inGames) {
                String join = cfg.getString(key + ".join-command", "");
                if (!join.isBlank() && !join.contains("{arena}")) {
                    noArena++;
                }
            }
        }

        // ⑤ **显示名只有一个事实源**（R1）：`plugin.yml` 的 `minigame.name`。
        //    派对为了自己的 UI 会把语言包写在 ArcadeParty/config.yml 的 `games.<key>.display`，
        //    两份名字不一致时，菜单（registry）和派对（配置）会对同一个游戏叫不同名字。
        java.util.List<String> nameDrift = new java.util.ArrayList<>();
        var partyCfgFile = new java.io.File(
                plugin.getDataFolder().getParentFile(), "ArcadeParty/config.yml");
        if (partyCfgFile.isFile()) {
            var partyCfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(partyCfgFile);
            var gamesSec = partyCfg.getConfigurationSection("games");
            var registry = plugin.getRegistry();
            if (gamesSec != null && registry != null) {
                for (String key : gamesSec.getKeys(false)) {
                    String inParty = gamesSec.getString(key + ".display", "");
                    // 派对配置用的是**小写游戏 key**，注册表要按 key 查（按名字查会落空）
                    String regDisplay = registry.displayOfKey(key);
                    if (regDisplay == null || inParty == null || inParty.isBlank()) {
                        continue;
                    }
                    if (!inParty.equals(regDisplay)) {
                        nameDrift.add(key + "（注册表=" + regDisplay + " / 派对=" + inParty + "）");
                    }
                }
            }
        }

        // ⑥ 注册表里登记了 key 的游戏数（供确认 plugin.yml 的 minigame.key 是否齐全）
        int regKeys = plugin.getRegistry() == null ? 0 : plugin.getRegistry().keys().size();
        plugin.getLogger().info("[key审计] 注册表已登记小写 key " + regKeys + " 个");
        boolean clean = noCmd.isEmpty() && noMap.isEmpty() && subNoMap.isEmpty() && nameDrift.isEmpty();
        if (clean) {
            plugin.getLogger().info("[key审计] 游戏 key 一致：maps.yml " + inMaps.size()
                    + " 个 / games.yml " + inGames.size() + " 个 / 派对子游戏 "
                    + com.hub.room.PartyGames.size() + " 个（其中 " + noArena
                    + " 个是单场地型、join 命令不带 {arena}）");
            return;
        }
        if (!noCmd.isEmpty()) {
            plugin.getLogger().warning("[key审计] 这些游戏有地图但 games.yml 里没有 join-command"
                    + "（造得出房间、进不去）：" + noCmd);
        }
        if (!noMap.isEmpty()) {
            plugin.getLogger().warning("[key审计] 这些 key 在 games.yml 里但 maps.yml 里没有地图"
                    + "（永远造不出房间）：" + noMap);
        }
        if (!subNoMap.isEmpty()) {
            plugin.getLogger().warning("[key审计] 派对的子小游戏在 maps.yml 里没有地图"
                    + "（派对永远选不到它）：" + subNoMap);
        }
        if (!nameDrift.isEmpty()) {
            plugin.getLogger().warning("[key审计] 显示名有两份且不一致（R1：应当只有 plugin.yml 的"
                    + " minigame.name 一份）：" + nameDrift);
        }
    }

    /** 读 games.yml（与 RoomActions 同源）。 */
    private static org.bukkit.configuration.ConfigurationSection gamesCfg() {
        var hub = org.bukkit.Bukkit.getPluginManager().getPlugin("HubCore");
        if (hub == null) {
            return new org.bukkit.configuration.MemoryConfiguration();
        }
        java.io.File f = new java.io.File(hub.getDataFolder(), "games.yml");
        return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f);
    }

    /**
     * 启动审计（R3 失败可见）：菜单里如果还留着指向"已房间化游戏"的直连命令
     * （`cmd:gtb join` 这种），**开服时就报出来**。
     *
     * <p>为什么不自动改写：菜单是运维的东西，重构期的兜底会把"配置错了"藏起来，
     * 等重构完就变成永久的技术债。正确做法是让它响，然后改数据 ——
     * 游戏槽位的 action 应该是 `game:<显示名>`，由框架派生房间流程（R1 单一事实源）。
     */
    public void auditMenuActions() {
        var items = plugin.getConfig().getConfigurationSection("menu.items");
        if (items == null) {
            return;
        }
        int stale = 0;
        for (String slot : items.getKeys(false)) {
            String action = items.getString(slot + ".action", "");
            if (!action.toLowerCase(java.util.Locale.ROOT).startsWith("cmd:")) {
                continue;
            }
            String cmd = action.substring(4).trim();
            if (cmd.isEmpty()) {
                continue;
            }
            String head = cmd.split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);
            String roomGame = matchRoomGame(head);
            if (roomGame != null) {
                stale++;
                plugin.getLogger().warning("[/hub 菜单] 槽位 " + slot + " 的 action 是 `" + action
                        + "`，但游戏 " + roomGame + " 已房间化 —— 直连命令已不可用，"
                        + "请改成 `game:<显示名>`（例：game:建筑猜猜乐）");
            }
        }
        if (stale > 0) {
            plugin.getLogger().warning("[/hub 菜单] 共 " + stale + " 个槽位需要修正"
                    + "（重构后游戏只能从房间进，菜单应使用 game: 动作）");
        }
    }

    /** 点游戏图标：先处理专用菜单和房间列表，再处理遗留场地。 */
    private void clickGame(Player p, String game) {
        var registry = plugin.getRegistry();
        String key = layout().gameEntryKey(game);
        var gameInfo = registry.get(game);
        if (key != null || gameInfo != null) {
            var config = gamesCfg();
            String legacyCommand = gameInfo == null ? ""
                    : config.getString("games." + gameInfo.id() + ".menu-command", "");
            String menuCommand = (key == null ? legacyCommand
                    : config.getString("games." + key + ".menu-command", legacyCommand)).trim();
            if (!menuCommand.isEmpty()) {
                p.closeInventory();
                // 游戏自己的创建菜单可能需要打开新库存，等当前点击事件收尾后再执行。
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (p.isOnline()) {
                        com.hub.room.RoomContext.dispatch(p, menuCommand);
                    }
                });
                return;
            }
        }
        // R3：房间化分流要放在**这一层**，不能只在 joinArena 里做 ——
        // 因为"只有 1 个场地"的游戏会走到下面的 bestJoinCommand + dispatchCommand，
        // 那条路径**根本不经过 joinArena**（曾经因此让房间流程在最常见的入口上失效）。
        if (openRoomMenu(p, matchRoomGame(key == null ? game : key))) {
            return;
        }
        Map<String, ArenaInfo> arenas = arenasOf(game);
        if (arenas.size() != 1) {
            p.closeInventory();
            openArenaMenu(p, game);
            return;
        }
        String cmd = bestJoinCommand(game);
        if (cmd == null) {
            // 没有等待中的场地，但这一局正在打 → 点图标直接进入观战
            if (isGameRunning(game)) {
                p.closeInventory();
                // 只有 1 个场地时 arena 就是它；多场地走到这里是"没有进行中的场地"，用空串兜底
                String only = arenas.size() == 1 ? arenas.keySet().iterator().next() : "";
                spectateGame(p, game, only);
                return;
            }
            p.sendMessage(LEGACY.deserialize("&c该模式当前没有等待中的场地。"));
            return;
        }
        p.closeInventory();
        Bukkit.dispatchCommand(p, cmd);
    }

    /** 加入指定场地（状态不是等待中就只提示）。 */
    private void joinArena(Player p, String game, String arena) {
        // R3：这个游戏已经登记了模板 -> 走**房间流程**（选房 UI），不再直接进静态场地。
        // 没有模板的游戏保持旧行为 —— 这样房间化可以按游戏逐个开启，不用一次性全切。
        // 菜单里是**显示名**（"建筑猜猜乐"），模板登记的是 gameKey（"gtb"）——
        // 先让注册表把显示名解析成 id，再按 id 找模板（大小写不敏感）。
        if (openRoomMenu(p, matchRoomGame(game))) {
            return;
        }
        if (arena == null || arena.isEmpty()) {
            p.sendMessage(LEGACY.deserialize("&c这个槽位还没绑定场地，请找 OP 用 /hub menu edit 设置。"));
            return;
        }
        ArenaInfo info = arenaInfo(game, arena);
        if (info == null || info.state() != GameState.WAITING) {
            // 正在打的对局：点红色羊毛 = 进去观战（有上报落点就落到落点）
            if (info != null && info.state() == GameState.PLAYING) {
                p.closeInventory();
                spectateGame(p, game, arena);
                return;
            }
            String extra = info == null ? null : info.extra();
            p.sendMessage(LEGACY.deserialize("&c场地 &e" + arena + "&c 正在游戏中"
                    + (extra == null || extra.isEmpty() ? "。" : "（" + extra + "）。")));
            return;
        }
        String cmd = joinCommand(game, arena);
        if (cmd == null) {
            p.sendMessage(LEGACY.deserialize("&c该游戏没有配置 join-prefix，OP 可用 /hub menu action 改成 cmd: 动作。"));
            return;
        }
        p.closeInventory();
        Bukkit.dispatchCommand(p, cmd);
    }

    /** 子菜单槽位对应的场地名（按 config 里 arena:<游戏>|<场地> 反查；失败再按场地列表顺序兜底）。 */
    private String arenaOfSlot(String game, int slot) {
        for (Map.Entry<String, MenuLayout.SubItem> e : layout().subItems(game).entrySet()) {
            MenuLayout.SubItem item = e.getValue();
            String action = item == null ? null : item.action();
            if (action != null && action.startsWith("arena:")) {
                String[] parts = action.substring("arena:".length()).split("\\|", 2);
                if (parts.length == 2 && slotMatches(game, e.getKey(), parts[1], slot)) {
                    return parts[1];
                }
            }
        }
        int i = 0;
        for (String arena : arenasOf(game).keySet()) {
            if (i == slot) {
                return arena;
            }
            i++;
        }
        return null;
    }

    /** 该场地条目是不是占着这个槽位（键是数字就直接比，否则按渲染时的顺序推）。 */
    private boolean slotMatches(String game, String key, String arena, int slot) {
        try {
            return Integer.parseInt(key.trim()) == slot;
        } catch (NumberFormatException ignored) {
            // 键是场地名：槽位是渲染时按场地顺序分配的
        }
        int i = 0;
        for (String a : arenasOf(game).keySet()) {
            if (i == slot) {
                return a.equals(arena);
            }
            i++;
        }
        return false;
    }

    /** 该游戏人最多的等待中场地；没有任何场地信息时回退配置的静态 command（如 gtb join）。 */
    private String bestJoinCommand(String game) {
        Map<String, ArenaInfo> arenas = arenasOf(game);   // 已按多房间聚合
        if (arenas != null && !arenas.isEmpty()) {
            String best = null;
            int bestPlayers = -1;
            for (Map.Entry<String, ArenaInfo> e : arenas.entrySet()) {
                if (e.getValue().state() == GameState.WAITING && e.getValue().players() > bestPlayers) {
                    best = e.getKey();
                    bestPlayers = e.getValue().players();
                }
            }
            if (best != null) {
                return joinCommand(game, best);
            }
        }
        return staticCommand(game);
    }

    /** 加入指定场地的命令：join-prefix + 场地名（如 "duel join test1"）。 */
    private String joinCommand(String game, String arena) {
        String prefix = joinPrefix(game);
        if (prefix == null || prefix.isEmpty()) {
            return null;
        }
        return (arena == null || arena.isEmpty()) ? prefix : prefix + " " + arena;
    }

    /** 配置 games 段的 join-prefix（加入场地用命令前缀，如 duel join / hp join / tr join / gtb join）。 */
    private String joinPrefix(String game) {
        for (Map<?, ?> raw : plugin.getConfig().getMapList("games")) {
            Object nameObj = raw.get("name");
            String name = nameObj == null ? "游戏" : String.valueOf(nameObj);
            if (name.equals(game)) {
                Object c = raw.get("join-prefix");
                return c == null ? null : String.valueOf(c);
            }
        }
        return null;
    }

    /** 配置 games 段的静态 command（直接执行，如 gtb join）。 */
    private String staticCommand(String game) {
        for (Map<?, ?> raw : plugin.getConfig().getMapList("games")) {
            Object nameObj = raw.get("name");
            String name = nameObj == null ? "游戏" : String.valueOf(nameObj);
            if (name.equals(game)) {
                Object c = raw.get("command");
                return c == null ? null : String.valueOf(c);
            }
        }
        return null;
    }

    // ---------- 游戏状态（tab） ----------

    /** 玩家进入某游戏等待室（等待中）。兼容旧接口：以前 setGame 表示进入游戏，现在默认视为“等待中”。 */
    public void setGame(UUID player, String gameName) {
        setGameState(player, gameName, GameState.WAITING);
    }

    /** 游戏正式开始，玩家已加入对局。 */
    public void setPlaying(UUID player, String gameName) {
        setGameState(player, gameName, GameState.PLAYING);
    }

    /** 设置玩家在某游戏中的状态。 */
    public void setGameState(UUID player, String gameName, GameState state) {
        if (gameName == null || state == null) {
            return;
        }
        gameMap.put(player, new PlayerGame(plugin.getRegistry().canonicalName(gameName), state));
    }

    public void clearGame(UUID player) {
        gameMap.remove(player);
        tabNameColor.remove(player);
        stopSpectating(player);
    }

    /** 玩家当前上报的游戏显示名；不在任何游戏中返回 null。 */
    @Override
    public String gameOf(UUID player) {
        PlayerGame pg = gameMap.get(player);
        return pg == null ? null : pg.game();
    }

    /** 小游戏插件覆盖玩家 tab 名字颜色（如绿茵足球红/蓝队）；null/空串恢复默认。 */
    @Override
    public void setTabNameColor(UUID player, String colorCode) {
        if (player == null) {
            return;
        }
        if (colorCode == null || colorCode.isEmpty()) {
            tabNameColor.remove(player);
        } else {
            tabNameColor.put(player, colorCode);
        }
    }

    public String getGame(UUID player) {
        PlayerGame pg = gameMap.get(player);
        return pg == null ? null : pg.game();
    }

    public GameState getState(UUID player) {
        PlayerGame pg = gameMap.get(player);
        return pg == null ? null : pg.state();
    }

    /** 玩家是否在大厅（未加入任何游戏）。 */
    public boolean isInLobby(UUID id) {
        return gameMap.get(id) == null;
    }

    /** 每秒刷新 tab：头部按游戏分区、名单四列排布，玩家列表按游戏排序。 */
    public void refreshTab() {
        // 按游戏与状态收集在线玩家
        List<Player> lobby = new ArrayList<>();
        Map<String, List<Player>> waiting = new LinkedHashMap<>();
        Map<String, List<Player>> playing = new LinkedHashMap<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            RoomGui.refreshRooms(p);
            PlayerGame pg = gameMap.get(p.getUniqueId());
            if (pg == null) {
                lobby.add(p);
            } else if (pg.state() == GameState.WAITING) {
                waiting.computeIfAbsent(pg.game(), k -> new ArrayList<>()).add(p);
            } else {
                playing.computeIfAbsent(pg.game(), k -> new ArrayList<>()).add(p);
            }
        }

        // 分区顺序：已登记游戏（配置 + 自动发现）在前，未登记的兜底游戏在后
        List<String> keys = new ArrayList<>();
        for (GameInfo g : plugin.getRegistry().getGames()) {
            keys.add(g.displayName());
        }
        for (String k : waiting.keySet()) {
            if (!keys.contains(k)) {
                keys.add(k);
            }
        }
        for (String k : playing.keySet()) {
            if (!keys.contains(k)) {
                keys.add(k);
            }
        }

        // 玩家列表里的排序号：同游戏的人挨在一起。listOrder 越大越靠前，
        // 所以大厅给最大号，游戏按分区顺序递减（与头部展示顺序一致）。
        Map<String, Integer> orderByGame = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            orderByGame.put(keys.get(i), (keys.size() - i) * 100);
        }
        int lobbyOrder = (keys.size() + 1) * 100;

        StringBuilder hb = new StringBuilder();
        String title = plugin.getConfig().getString("tab.header-title", "&6&l========== 小游戏服 ==========");
        if (title != null && !title.isEmpty()) {
            hb.append(title).append('\n');
        }
        // 头部里的「大厅 / 游戏分区 + 玩家名」整块开关（tab.show-player-sections，默认关）
        if (plugin.getConfig().getBoolean("tab.show-player-sections", false)) {
            if (!lobby.isEmpty()) {
                hb.append("&7&l■ 大厅 &7(").append(lobby.size()).append(")\n");
                hb.append("&7").append(lobby.stream().map(Player::getName).collect(Collectors.joining("&7, "))).append("\n");
            }
            // 默认始终显示所有已登记游戏分区（每个游戏一个分区），空分区也显示（0）
            boolean showEmpty = plugin.getConfig().getBoolean("tab.show-empty-games", true);
            for (String game : keys) {
                List<Player> ws = waiting.get(game);
                List<Player> ps = playing.get(game);
                int count = (ws == null ? 0 : ws.size()) + (ps == null ? 0 : ps.size());
                if (count == 0 && !showEmpty) {
                    continue;
                }
                char color = colorFor(game);
                hb.append("&").append(color).append("&l■ ").append(game).append(" &7(").append(count).append(")\n");
                if (ws != null && !ws.isEmpty()) {
                    hb.append("  &e[等待中] ").append(ws.stream().map(p -> nameIn(p, 'e')).collect(Collectors.joining("&7, "))).append("\n");
                }
                if (ps != null && !ps.isEmpty()) {
                    hb.append("  &a[已加入] ").append(ps.stream().map(p -> nameIn(p, 'a')).collect(Collectors.joining("&7, "))).append("\n");
                }
            }
        }
        // 头部文字先缓存下来：动画任务只重发头部/底部，不重建整份名单
        // 去掉最后一行的换行，否则 tab 会多渲染一行空白
        if (hb.length() > 0 && hb.charAt(hb.length() - 1) == '\n') {
            hb.setLength(hb.length() - 1);
        }
        headerBase = hb.toString();

        // 固定格子布局：把玩家按 大厅 → 各游戏 的顺序填进槽位（其余槽位由假条目占满）
        boolean layoutOn = tabLayout.isEnabled();
        if (layoutOn) {
            List<Player> ordered = new ArrayList<>(lobby);
            for (String game : keys) {
                List<Player> ws = waiting.get(game);
                if (ws != null) {
                    ordered.addAll(ws);
                }
                List<Player> ps = playing.get(game);
                if (ps != null) {
                    ordered.addAll(ps);
                }
            }
            tabLayout.apply(ordered);
        }

        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerGame pg = gameMap.get(p.getUniqueId());
            String name = p.getName();
            int order = lobbyOrder;
            String ping = pingTag(p);
            if (pg == null) {
                p.playerListName(LEGACY.deserialize("&7" + name + ping));
            } else {
                Integer gameOrder = orderByGame.get(pg.game());
                if (gameOrder != null) {
                    order = gameOrder;
                }
                if (pg.state() == GameState.WAITING) {
                    boolean ready = ReadyItems.isReady(p.getUniqueId());
                    String stateColor = ready ? "&b" : "&e";
                    p.playerListName(LEGACY.deserialize(stateColor + "[" + (ready ? "已准备" : "未准备")
                            + "·&" + colorFor(pg.game()) + pg.game() + stateColor + "] " + coloredName(p) + ping));
                } else if (ArcadeBridge.isInRound(p.getUniqueId())) {
                    p.playerListName(LEGACY.deserialize("&6[游玩中·&e街机派对&6] " + coloredName(p) + ping));
                } else {
                    p.playerListName(LEGACY.deserialize("&a[已加入·&" + colorFor(pg.game()) + pg.game()
                            + "&a] " + coloredName(p) + ping));
                }
            }
            if (!layoutOn) {
                p.setPlayerListOrder(order);
            }
        }
        sendHeaderFooter(headerBase);
    }

    /** 玩家名字后面的延迟数字（`tab.show-ping`）。 */
    private String pingTag(Player p) {
        if (!plugin.getConfig().getBoolean("tab.show-ping", true)) {
            return "";
        }
        int ping = Math.max(0, p.getPing());
        char color = ping < 100 ? 'a' : ping < 200 ? 'e' : ping < 400 ? '6' : 'c';
        return " &8[&" + color + ping + "ms&8]";
    }

    /** 只重发头部/底部（动画任务用，不重建玩家列表）。 */
    private void sendHeaderFooter(String base) {
        TabStats stats = tabStats();
        List<String> headerExtra = configLines("tab.header-extra");
        List<String> footerLines = configLines("tab.footer");
        for (Player p : Bukkit.getOnlinePlayers()) {
            String head = (headerExtra.isEmpty() ? "" : fillLines(headerExtra, p, stats) + '\n') + fill(base, p, stats);
            Component header = LEGACY.deserialize(head);
            Component footer = footerLines.isEmpty()
                    ? Component.empty()
                    : LEGACY.deserialize(fillLines(footerLines, p, stats));
            p.sendPlayerListHeaderAndFooter(header, footer);
        }
    }

    /** 每秒推进动画帧；任何一帧变化就重发头部/底部。 */
    public void tickTabAnimations() {
        if (animations.isEmpty() || headerBase == null) {
            return;
        }
        boolean changed = false;
        for (Animation animation : animations.values()) {
            if (++animation.tick >= animation.interval) {
                animation.tick = 0;
                animation.frame++;
                changed = true;
            }
        }
        if (changed) {
            sendHeaderFooter(headerBase);
        }
    }

    /** 从配置读 `tab.animations`（启动与 /hub reload 时调用）。 */
    public void reloadTabAnimations() {
        animations.clear();
        var section = plugin.getConfig().getConfigurationSection("tab.animations");
        if (section == null) {
            return;
        }
        for (String name : section.getKeys(false)) {
            var one = section.getConfigurationSection(name);
            if (one == null) {
                continue;
            }
            List<String> frames = new ArrayList<>(one.getStringList("frames"));
            if (frames.isEmpty()) {
                continue;
            }
            animations.put(name, new Animation(Math.max(1, one.getInt("interval", 10)), frames));
        }
    }

    /** tab 头部/底部用到的实时数据（每秒刷新一次）。 */
    private record TabStats(String time, String date, int online, int max,
                            long usedMb, long maxMb, String tps) {
    }

    private TabStats tabStats() {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
        long max = rt.maxMemory() / 1048576L;
        double tps = 20.0;
        double[] recent = Bukkit.getTPS();
        if (recent.length > 0) {
            tps = Math.min(20.0, recent[0]);
        }
        return new TabStats(
                java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")),
                java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("MM-dd")),
                Bukkit.getOnlinePlayers().size(),
                Bukkit.getMaxPlayers(),
                used, max,
                String.format(java.util.Locale.ROOT, "%.1f", tps));
    }

    private String fillLines(List<String> lines, Player player, TabStats stats) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(fill(line, player, stats));
        }
        return sb.toString();
    }

    private String fill(String line, Player player, TabStats stats) {
        String out = line
                .replace("{time}", stats.time())
                .replace("{date}", stats.date())
                .replace("{online}", String.valueOf(stats.online()))
                .replace("{max}", String.valueOf(stats.max()))
                .replace("{mem-used}", String.valueOf(stats.usedMb()))
                .replace("{mem-max}", String.valueOf(stats.maxMb()))
                .replace("{tps}", stats.tps());
        if (out.contains("{ping}")) {
            out = out.replace("{ping}", String.valueOf(player == null ? 0 : player.getPing()));
        }
        for (Map.Entry<String, Animation> entry : animations.entrySet()) {
            if (out.contains("{anim:")) {
                out = out.replace("{anim:" + entry.getKey() + "}", entry.getValue().current());
            }
        }
        return out;
    }

    /** 读一组文本行（YAML 字符串或字符串列表都认；空值 = 没有）。 */
    private List<String> configLines(String path) {
        Object raw = plugin.getConfig().get(path);
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        } else if (raw != null) {
            String s = String.valueOf(raw);
            if (!s.isEmpty()) {
                out.addAll(List.of(s.split("\n", -1)));
            }
        }
        return out;
    }

    /** 分区名单里的名字：有 tab 颜色覆盖用覆盖色，否则用分区默认色。 */
    private String nameIn(Player p, char def) {
        String c = tabNameColor.get(p.getUniqueId());
        return "&" + (c == null ? String.valueOf(def) : c) + p.getName();
    }

    /** 玩家列表名的名字段：有覆盖时切到覆盖色，无覆盖返回原名（继承前缀色）。 */
    private String coloredName(Player p) {
        String c = tabNameColor.get(p.getUniqueId());
        return c == null ? p.getName() : "&" + c + p.getName();
    }

    /** 游戏分区标题颜色：注册表颜色 > 兼容旧版硬编码 > 默认青色。 */
    private char colorFor(String game) {        GameInfo info = plugin.getRegistry().get(game);
        if (info != null && info.hasColor()) {
            return info.color();
        }
        switch (game) {
            case "猜猜乐":
            case "建筑猜猜乐":
                return '6';
            case "决斗":
            case "单挑 PvP":
                return 'c';
            case "烫手山芋":
                return 'e';
            case "TNT Run":
                return 'a';
            case "雪塔大作战":
                return 'b';
            default:
                return 'b';
        }
    }

    /** 菜单条目（已废弃：菜单现在按槽位构建，见 openMenu/handleMenuClick）。 */
}
