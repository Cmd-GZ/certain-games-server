package com.dreamcore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class DreamCorePlugin extends JavaPlugin implements CommandExecutor, TabCompleter {

    private World dreamWorld;
    private DreamChunkGenerator generator;
    private PregenTask pregen;
    private String worldName;
    private int borderSize;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        worldName = getConfig().getString("world-name", "world_dream");
        long seed = getConfig().getLong("seed", 20261201L);
        borderSize = Math.max(32, getConfig().getInt("border-size", 320));
        int half = Math.max(1, borderSize / 32);
        generator = new DreamChunkGenerator(seed, half);

        dreamWorld = Bukkit.getWorld(worldName);
        if (dreamWorld == null) {
            WorldCreator creator = new WorldCreator(worldName);
            creator.environment(World.Environment.NORMAL);
            creator.type(WorldType.NORMAL);
            creator.seed(seed);
            creator.generator(generator);
            creator.biomeProvider(new DreamBiomeProvider());
            creator.generateStructures(false);
            dreamWorld = creator.createWorld();
        }
        if (dreamWorld == null) {
            getLogger().severe("梦核世界创建失败，插件停用。");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        applyRules();
        getServer().getPluginManager().registerEvents(new VoidRescueListener(dreamWorld), this);
        PluginCommand command = getCommand("dream");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        getLogger().info("DreamCore 已启用。世界=" + dreamWorld.getName()
                + "，边界=" + borderSize + " 格（" + (half * 2) + "x" + (half * 2) + " 区块）");
    }

    private void applyRules() {
        dreamWorld.setAutoSave(true);
        dreamWorld.setKeepSpawnInMemory(true);
        dreamWorld.setTime(getConfig().getLong("fixed-time", 6000L));
        dreamWorld.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        dreamWorld.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        dreamWorld.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        dreamWorld.setGameRule(GameRule.DO_FIRE_TICK, false);
        dreamWorld.setGameRule(GameRule.MOB_GRIEFING, false);
        dreamWorld.setGameRule(GameRule.KEEP_INVENTORY, true);
        dreamWorld.setGameRule(GameRule.FALL_DAMAGE, false);
        dreamWorld.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
        dreamWorld.setDifficulty(Difficulty.PEACEFUL);
        dreamWorld.setStorm(false);
        dreamWorld.setThundering(false);

        WorldBorder border = dreamWorld.getWorldBorder();
        border.setCenter(0.0, 0.0);
        border.setSize(borderSize);
        border.setWarningDistance(8);
        border.setDamageAmount(0.0);
        border.setDamageBuffer(0.0);

        dreamWorld.setSpawnLocation(0, DreamChunkGenerator.GROUND_Y + 1, 8);
        dreamWorld.getChunkAt(0, 0);
    }

    @Override
    public void onDisable() {
        if (pregen != null) {
            pregen.cancel();
            pregen = null;
        }
        if (dreamWorld != null) {
            dreamWorld.save();
        }
    }

    public void onPregenFinished(PregenTask task) {
        if (pregen == task) {
            pregen = null;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("info")) {
            sender.sendMessage(prefix("世界 " + worldName + "，边界 " + borderSize
                    + " 格，种子 " + generator.seed()
                    + "，预生成 " + (pregen == null ? "空闲" : "进行中")));
            sender.sendMessage(prefix("/dream tp 传送；/dream pregen [半宽] 预生成；/dream stop 停止"));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "tp" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(prefix("只有玩家可以传送。"));
                    return true;
                }
                player.teleport(dreamWorld.getSpawnLocation());
                player.sendMessage(prefix("你醒在了梦里。"));
                return true;
            }
            case "pregen" -> {
                if (!sender.hasPermission("dreamcore.admin")) {
                    sender.sendMessage(prefix("需要 dreamcore.admin 权限。"));
                    return true;
                }
                if (pregen != null) {
                    sender.sendMessage(prefix("预生成已经在进行了。"));
                    return true;
                }
                int maxHalf = generator.halfChunks();
                int half = maxHalf;
                if (args.length > 1) {
                    try {
                        half = Math.max(1, Math.min(maxHalf, Integer.parseInt(args[1])));
                    } catch (NumberFormatException ex) {
                        sender.sendMessage(prefix("半宽必须是数字（1-" + maxHalf + "）。"));
                        return true;
                    }
                }
                pregen = new PregenTask(this, dreamWorld, half,
                        getConfig().getInt("pregen-chunks-per-tick", 3));
                pregen.start();
                sender.sendMessage(prefix("开始预生成 " + (half * 2) + "x" + (half * 2) + " 区块。"));
                return true;
            }
            case "stop" -> {
                if (!sender.hasPermission("dreamcore.admin")) {
                    sender.sendMessage(prefix("需要 dreamcore.admin 权限。"));
                    return true;
                }
                if (pregen == null) {
                    sender.sendMessage(prefix("当前没有预生成任务。"));
                    return true;
                }
                pregen.cancel();
                pregen = null;
                sender.sendMessage(prefix("已停止预生成。"));
                return true;
            }
            default -> {
                sender.sendMessage(prefix("用法: /dream <info|tp|pregen [半宽]|stop>"));
                return true;
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(List.of("info", "tp", "pregen", "stop"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("pregen")) {
            return filter(List.of(String.valueOf(generator.halfChunks())), args[1]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.startsWith(prefix)) {
                out.add(option);
            }
        }
        return out;
    }

    private static Component prefix(String text) {
        return Component.text("[梦核] ", NamedTextColor.LIGHT_PURPLE)
                .append(Component.text(text, NamedTextColor.WHITE));
    }
}
