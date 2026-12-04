package com.bridge.hook;

import com.bridge.BridgePlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;

/**
 * 可选的 BedWars1058 对接（用反射，不产生编译期依赖）。
 * <p>
 * 只用两个 API：{@code IArena getArenaByPlayer(Player)} 判断是否在游戏里，
 * {@code String getLobbyWorld()} 拿到 BedWars 的大厅世界名。
 * 退出游戏直接派发 BedWars 自己的 {@code /bw leave}，这样统计、结算、回大厅都由它自己处理。
 */
public final class BedWarsHook {

    private static final String API_CLASS = "com.andrei1058.bedwars.api.BedWars";

    private final BridgePlugin plugin;
    private boolean resolved;
    private Object api;
    private Method getArenaUtil;
    private Method getArenaByPlayer;
    private Method getLobbyWorld;

    public BedWarsHook(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    /** BedWars1058 是否可用。 */
    public boolean available() {
        resolve();
        return api != null;
    }

    /** 玩家是否正在 BedWars 对局里（含观战）。 */
    public boolean inGame(Player player) {
        if (player == null) {
            return false;
        }
        resolve();
        if (api == null || getArenaByPlayer == null) {
            return false;
        }
        try {
            Object target = api;
            if (getArenaUtil != null) {
                target = getArenaUtil.invoke(api);
                if (target == null) {
                    return false;
                }
            }
            return getArenaByPlayer.invoke(target, player) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** BedWars 大厅世界名，没有配置/不可用时返回 null。 */
    public String lobbyWorld() {
        resolve();
        if (api == null || getLobbyWorld == null) {
            return null;
        }
        try {
            Object value = getLobbyWorld.invoke(api);
            if (value instanceof String && !((String) value).trim().isEmpty()) {
                return (String) value;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 让玩家退出 BedWars 对局（BedWars 会自己把他送回它配置的大厅）。 */
    public void leave(Player player) {
        if (player == null) {
            return;
        }
        try {
            player.performCommand("bw leave");
        } catch (Throwable t) {
            plugin.debug("调用 BedWars 离开失败: " + t);
        }
    }

    /** 该玩家是否处在 BedWars 大厅世界。 */
    public boolean inLobbyWorld(Player player) {
        String world = lobbyWorld();
        return player != null && world != null && player.getWorld().getName().equalsIgnoreCase(world);
    }

    private void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars1058");
            if (bedWars == null) {
                return;
            }
            // 必须用 BedWars 自己的类加载器，插件之间的 Class.forName 默认互相不可见。
            ClassLoader loader = bedWars.getClass().getClassLoader();
            Class<?> apiClass = Class.forName(API_CLASS, true, loader);
            RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(apiClass);
            if (registration != null) {
                api = registration.getProvider();
            }
            if (api == null) {
                // 部分 BedWars1058 版本不注册 ServicesManager，只暴露静态 BedWars.getAPI()
                Class<?> mainClass = Class.forName("com.andrei1058.bedwars.BedWars", true, loader);
                api = mainClass.getMethod("getAPI").invoke(null);
            }
            if (api == null) {
                plugin.debug("BedWars1058 已安装但没有可用的 API 实例，跳过对接。");
                return;
            }
            try {
                getArenaUtil = apiClass.getMethod("getArenaUtil");
                Class<?> arenaUtilClass = Class.forName("com.andrei1058.bedwars.api.BedWars$ArenaUtil", true, loader);
                getArenaByPlayer = arenaUtilClass.getMethod("getArenaByPlayer", Player.class);
            } catch (NoSuchMethodException ignored) {
                // 早期版本把 getArenaByPlayer 直接放在 API 接口上
                getArenaUtil = null;
                getArenaByPlayer = apiClass.getMethod("getArenaByPlayer", Player.class);
            }
            getLobbyWorld = apiClass.getMethod("getLobbyWorld");
            plugin.debug("已对接 BedWars1058，大厅世界: " + lobbyWorld());
        } catch (Throwable t) {
            api = null;
            getArenaByPlayer = null;
            plugin.debug("BedWars1058 对接失败: " + t);
        }
    }
}
