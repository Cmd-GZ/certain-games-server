package com.bridge;

import com.bridge.util.Packets;
import com.bridge.util.Text;
import com.bridge.util.Yaml;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语言文件：内置默认中文，首次运行生成 lang.yml；缺的键会自动补回。
 * <p>
 * 文本里用 &amp; 表示颜色；占位符写成 {name}，用 get(key, "name", value) 替换。
 */
public class Lang {

    private final BridgePlugin plugin;
    private final File file;
    private final Map<String, Object> defaults = new LinkedHashMap<String, Object>();
    private final Map<String, Object> values = new LinkedHashMap<String, Object>();

    public Lang(BridgePlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "lang.yml");
        buildDefaults();
        load();
    }

    public void load() {
        values.clear();
        values.putAll(defaults);
        YamlConfiguration yaml = Yaml.load(file);
        for (String key : defaults.keySet()) {
            if (yaml.contains(key)) {
                Object value = yaml.get(key);
                if (value != null) {
                    values.put(key, value);
                }
            } else {
                // 只补缺失的键，已有的自定义文本保持不变
                yaml.set(key, defaults.get(key));
            }
        }
        // 旧版 lang.yml 的帮助列表里没有 /bridge kit 这一行，升级时补进去
        Object helpValue = yaml.get("help");
        if (helpValue instanceof List) {
            List<String> lines = new ArrayList<String>();
            for (Object line : (List<?>) helpValue) {
                lines.add(String.valueOf(line));
            }
            boolean hasKit = false;
            for (String line : lines) {
                if (line.contains("bridge kit")) {
                    hasKit = true;
                    break;
                }
            }
            if (!hasKit) {
                String kitLine = null;
                Object defaultsValue = defaults.get("help");
                if (defaultsValue instanceof List) {
                    for (Object line : (List<?>) defaultsValue) {
                        if (String.valueOf(line).contains("bridge kit")) {
                            kitLine = String.valueOf(line);
                            break;
                        }
                    }
                }
                if (kitLine != null) {
                    int at = lines.size();
                    for (int i = 0; i < lines.size(); i++) {
                        if (lines.get(i).contains("bridge menu")) {
                            at = i + 1;
                            break;
                        }
                    }
                    lines.add(at, kitLine);
                    yaml.set("help", lines);
                    values.put("help", lines);
                }
            }
        }
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().warning("无法创建插件数据目录。");
        }
        ensureHelpLine(yaml, "bridge spectate", "&e/bridge spectate &7- 观战进行中的对局", "bridge kit");
        // 6 件套 → 8 件套(三组方块)的文案升级，只替换仍是旧默认文本的服务器
        upgrade(yaml, "kit.reset", "&a已恢复默认物品栏：剑0 弓1 苹果2 镐3 方块4 箭9。",
                "&a已恢复默认物品栏：剑0 弓1 苹果2 镐3 方块4/5/6 箭9。");
        upgrade(yaml, "kit.incomplete", "&c摆放不完整：剑、弓、苹果、镐、队伍方块、箭都要放在背包里。",
                "&c摆放不完整：剑、弓、苹果、镐、三组队伍方块、箭都要放在背包里。");
        upgrade(yaml, "kit.missing", "&c还差：&f{items}&c，请把 6 件套都放进格子里。",
                "&c还差：&f{items}&c，请把 8 件套都放进格子里。");
        Yaml.save(yaml, file);
    }

    /** 只在该键仍是旧默认文案时升级，保留服主自定义过的文本。 */
    private void upgrade(YamlConfiguration yaml, String key, String oldValue, String newValue) {
        Object value = yaml.get(key);
        if (value instanceof String && oldValue.equals(value)) {
            yaml.set(key, newValue);
            values.put(key, newValue);
        }
    }

    /** 老版本 lang.yml 的帮助列表缺新命令时补一行（插在 anchor 之前）。 */
    private void ensureHelpLine(YamlConfiguration yaml, String needle, String line, String anchorNeedle) {
        Object value = yaml.get("help");
        if (!(value instanceof List)) {
            return;
        }
        List<String> lines = new ArrayList<String>();
        for (Object item : (List<?>) value) {
            lines.add(String.valueOf(item));
        }
        for (String existing : lines) {
            if (existing.contains(needle)) {
                return;
            }
        }
        int at = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(anchorNeedle)) {
                at = i;
                break;
            }
        }
        lines.add(at, line);
        yaml.set("help", lines);
        values.put("help", lines);
    }

    /** 原始文本(已带颜色)。 */
    public String raw(String key) {
        Object value = values.get(key);
        if (value == null) {
            return key;
        }
        if (value instanceof List) {
            return String.valueOf(value);
        }
        return Text.color(String.valueOf(value));
    }

    /** 列表文本(已带颜色)。 */
    public List<String> list(String key) {
        List<String> result = new ArrayList<String>();
        Object value = values.get(key);
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                result.add(Text.color(String.valueOf(item)));
            }
        } else if (value != null) {
            result.add(Text.color(String.valueOf(value)));
        }
        return result;
    }

    /** 取文本并替换占位符。 */
    public String get(String key, Object... placeholders) {
        return format(raw(key), placeholders);
    }

    public static String format(String template, Object... placeholders) {
        if (template == null) {
            return "";
        }
        String result = template;
        if (placeholders != null) {
            for (int i = 0; i + 1 < placeholders.length; i += 2) {
                String name = String.valueOf(placeholders[i]);
                String value = String.valueOf(placeholders[i + 1]);
                result = result.replace("{" + name + "}", value);
            }
        }
        return result;
    }

    public String prefix() {
        return raw("prefix");
    }

    public void send(CommandSender sender, String key, Object... placeholders) {
        if (sender == null) {
            return;
        }
        String message = get(key, placeholders);
        for (String line : message.split("\n")) {
            sender.sendMessage(prefix() + line);
        }
    }

    /** 只发正文(不带前缀)，用于多行帮助。 */
    public void sendRaw(CommandSender sender, String key, Object... placeholders) {
        if (sender == null) {
            return;
        }
        for (String line : get(key, placeholders).split("\n")) {
            sender.sendMessage(line);
        }
    }

    public void title(Player player, String titleKey, String subtitleKey, Object... placeholders) {
        Packets.title(player, get(titleKey, placeholders),
                subtitleKey == null ? "" : get(subtitleKey, placeholders), 5, 30, 10);
    }

    public void title(Player player, String title, String subtitle) {
        Packets.title(player, title, subtitle, 5, 30, 10);
    }

    /** 修改某个键并保存(管理命令用)。 */
    public void set(String key, Object value) {
        values.put(key, value);
        YamlConfiguration yaml = Yaml.load(file);
        yaml.set(key, value);
        Yaml.save(yaml, file);
    }

    private void buildDefaults() {
        defaults.put("prefix", "&b&l战桥 &8» &f");
        defaults.put("no-permission", "&c你没有权限执行这个操作。");
        defaults.put("only-player", "&c这个命令只能由玩家执行。");
        defaults.put("unknown-command", "&c未知命令，输入 &e/bridge help &c查看帮助。");
        defaults.put("reload-done", "&a配置已重新加载。");

        // 大厅
        defaults.put("lobby.welcome", "&e欢迎来到战桥大厅！右键 NPC 或使用快捷栏选择模式。");
        defaults.put("lobby.world-missing", "&c大厅世界 &e{world} &c不存在，请检查配置。");
        defaults.put("lobby.returned", "&e你回到了大厅。");
        defaults.put("hub.teleported", "&a已返回起床大厅 &7(已自动退出当前对局)");
        defaults.put("bridge.lobby.teleported", "&a已返回战桥大厅 &7(已自动退出当前对局)");
        defaults.put("hub.no-player", "&c找不到在线玩家 &e{player}&c。");
        defaults.put("hub.no-destination", "&c没有可用的出生点：请用 &e/bridge admin lobby &c设置大厅，或安装并配置好 BedWars1058。");

        // 队列 / 队伍
        defaults.put("queue.joined", "&a已加入 &e{format} &a队列 &7({count}/{max})");
        defaults.put("queue.left", "&e你离开了队列。");
        defaults.put("queue.team-set", "&a你的队伍：{team} &7(开局时会自动平衡)");
        defaults.put("queue.team-full", "&c该队伍已满。");
        defaults.put("queue.full", "&c该模式已满，请换一个模式或稍后再试。");
        defaults.put("queue.no-arena", "&e没有空闲地图，已进入等待...");
        defaults.put("queue.in-game", "&c你已经在比赛/队列中。");

        // 比赛
        defaults.put("game.waiting-arena", "&7已进入场地 &e{arena}&7，在出生点等待其他玩家。");
        defaults.put("game.countdown", "&e&l{seconds}");
        defaults.put("game.countdown-sub", "&f准备战斗！");
        defaults.put("game.started", "&a&l战斗开始！");
        defaults.put("game.started-sub", "&f先到 &e{points} &f分获胜");
        defaults.put("game.goal", "&a&l进球！");
        defaults.put("game.goal-sub", "&f{scorer} &7将比分改写为 &c{red} &7- &9{blue}");
        defaults.put("game.sudden-death", "&c&l加时赛！&f先得分者获胜");
        defaults.put("game.time-up", "&e时间到！");
        defaults.put("game.win", "&6&l{team} &e获得了胜利！&7({reason})");
        defaults.put("game.win-sub", "&f本局比分 &c{red} &7- &9{blue}");
        defaults.put("game.lose", "&c很遗憾，本局失败。");
        defaults.put("game.ending", "&e比赛结束，{seconds} 秒后返回大厅。");
        defaults.put("game.leave", "&e你离开了比赛。");
        defaults.put("game.offline-grace", "&e{player} 掉线了，&f{seconds} &e秒内重连可继续比赛。");
        defaults.put("game.forfeit", "&c{player} 没有在规定时间内回来，比赛结束。");
        defaults.put("game.team-eliminated", "&c{team} 已经没有在线玩家，比赛结束。");
        defaults.put("game.respawn", "&7你已复活。");
        defaults.put("game.own-portal", "&7你从自家传送门回到了出生点。");
        defaults.put("game.kill", "&7[{killer_team}&7] &f{killer} &7击杀了 &7[{victim_team}&7] &f{victim}");
        defaults.put("game.void-kill", "&7[{killer_team}&7] &f{killer} &7把 &7[{victim_team}&7] &f{victim} &7打下了虚空");
        defaults.put("game.void", "&7[{victim_team}&7] &f{victim} &7掉进了虚空");
        defaults.put("game.join-mid", "&e{player} 加入了 {team}。");

        // 观战
        defaults.put("spectate.joined", "&a你正在观战 &e{arena}&a，用 &e/bridge leave &a退出观战。");
        defaults.put("spectate.left", "&e你已退出观战。");
        defaults.put("spectate.ended", "&e比赛已经结束，你已返回大厅。");
        defaults.put("spectate.closed", "&c这场比赛已经结束了。");
        defaults.put("spectate.world-missing", "&c地图世界未加载，暂时无法观战。");
        defaults.put("spectate.no-spawn", "&c这张地图没有可用的观战点/等待点，暂时无法观战。");
        defaults.put("spectate.self", "&c你已经在比赛中，不能观战。");
        defaults.put("spectate.not", "&7你当前不在观战。");
        defaults.put("spectate.already", "&7你已经在观战这场比赛了。");
        defaults.put("spectate.match-missing", "&c找不到可观看的对局 &e{id}&c。");

        // 建造
        defaults.put("block.not-allowed", "&c只能在游戏场地内放方块，基地/传送门/保护区不能放！");
        defaults.put("block.material-denied", "&c该方块不能放置！");
        defaults.put("block.cannot-break", "&c只能破坏玩家放下的方块，原始地图不能破坏！");
        defaults.put("block.portal-protected", "&c传送门附近不能建造！");

        // 统计
        defaults.put("stats.self", "&b你的战绩 &7| &f胜场 &a{wins} &7| &f败场 &c{losses} &7| &f进球 &e{goals} &7| &f场次 &f{matches}");
        defaults.put("stats.other", "&b{player} 的战绩 &7| &f胜场 &a{wins} &7| &f败场 &c{losses} &7| &f进球 &e{goals} &7| &f场次 &f{matches}");
        defaults.put("stats.kd", "&7击杀 &c{kills} &7| &7死亡 &8{deaths}");
        defaults.put("stats.empty", "&7该玩家还没有战绩。");
        defaults.put("stats.usage", "&c用法: /bridge stats [玩家]");
        defaults.put("top.header", "&b&l战桥排行榜 &7(按胜场)");
        defaults.put("top.line", "&e#{rank} &f{player} &7- &a{wins}胜 &c{losses}负 &e{goals}球");
        defaults.put("top.empty", "&7还没有任何战绩。");

        // 物品栏编辑
        defaults.put("kit.saved", "&a已保存你的默认物品栏，下次开局生效。");
        defaults.put("kit.reset", "&a已恢复默认物品栏：剑0 弓1 苹果2 镐3 方块4/5/6 箭9。");
        defaults.put("kit.incomplete", "&c摆放不完整：剑、弓、苹果、镐、三组队伍方块、箭都要放在背包里。");
        defaults.put("kit.missing", "&c还差：&f{items}&c，请把 8 件套都放进格子里。");
        defaults.put("kit.cursor", "&c请先把鼠标上拿着的东西放回格子，再点保存。");
        defaults.put("kit.duplicate", "&c同一件物品不能放两份。");
        defaults.put("kit.in-match", "&c比赛中不能编辑物品栏，请先退出比赛。");
        defaults.put("kit.arrow-cooldown", "&e箭矢补充中 &7- &f还有 &e{seconds} &f秒");
        defaults.put("kit.arrow-pending", "&e箭矢补充中…");

        // 管理员
        defaults.put("admin.help", Arrays.asList(
                "&b&l战桥 管理命令",
                "&e/bridge admin create <id> &7- 创建地图",
                "&e/bridge admin delete <id> &7- 删除地图",
                "&e/bridge admin list &7- 地图列表",
                "&e/bridge admin setup [地图] &7- 进入道具配置模式(像起床 ArenaSetup)",
                "&e/bridge admin setup stop &7- 退出配置模式并恢复物品栏",
                "&e/bridge admin wand &7- 获取选区工具(左键=点1 右键=点2，取你脚下的位置)",
                "&e/bridge admin setwait &7- 在脚下设置等待出生点(需在目标地图世界)",
                "&e/bridge admin setspectate &7- 设置观战点",
                "&e/bridge admin setspawn <队伍> &7- 添加一个队伍出生点(可多次)",
                "&e/bridge admin clearspawn <队伍> &7- 清空队伍出生点",
                "&e/bridge admin setfield &7- 把选区设为游戏场地(场地内可自由建造)",
                "&e/bridge admin setbase <队伍> &7- 把选区设为基地保护区(区内不能放方块)",
                "&e/bridge admin setportal <队伍> &7- 把选区设为队伍传送门",
                "&e/bridge admin setprotect <队伍> &7- 把选区加为队伍保护区",
                "&e/bridge admin clearprotect <队伍> &7- 清空队伍保护区",
                "&e/bridge admin save &7- 保存地图",
                "&e/bridge admin restore <id> &7- 强制还原地图方块",
                "&e/bridge admin reload &7- 重载配置",
                "&e/bridge admin setlobby &7- 设置大厅出生点",
                "&e/bridge admin npc create <menu|join:1v1> [名字] &7- 在脚下创建 NPC",
                "&e/bridge admin npc remove <id> &7- 删除 NPC",
                "&e/bridge admin npc list &7- NPC 列表",
                "&e/bridge admin start <format> [map] &7- 强制开始",
                "&e/bridge admin stop &7- 强制结束当前地图比赛"
        ));
        defaults.put("admin.select-first", "&c请先用 &e/bridge admin wand &c选择区域(左键点1，右键点2)。");
        defaults.put("admin.arena-created", "&a已创建地图 &e{id}&a，接着用 wand 选区配置吧。");
        defaults.put("admin.arena-exists", "&c地图 &e{id} &c已存在。");
        defaults.put("admin.arena-missing", "&c地图 &e{id} &c不存在。");
        defaults.put("admin.arena-deleted", "&e已删除地图 &f{id}&e。");
        defaults.put("admin.arena-list-header", "&b&l地图列表 &7({count})");
        defaults.put("admin.arena-list-line", "&e{id} &7| {ready} &7| 等待点 {waiting} &7| 红 {red} 蓝 {blue}");
        defaults.put("admin.ready-yes", "&a可开局");
        defaults.put("admin.ready-no", "&c未配置完整");
        defaults.put("admin.wand", "&a已收到选区工具：左键设置点1，右键设置点2。");
        defaults.put("admin.pos-set", "&a已设置点{pos}: &7{loc}");
        defaults.put("admin.spawn-added", "&a已为 {team} 添加出生点 #{index}。");
        defaults.put("admin.spawns-cleared", "&e已清空 {team} 的出生点。");
        defaults.put("admin.base-set", "&a已设置 {team} 的基地保护区（区内任何玩家都不能放方块）。");
        defaults.put("admin.portal-set", "&a已设置 {team} 的传送门（对手进入得分，自己进入回出生点）。");
        defaults.put("admin.field-set", "&a已设置游戏场地（体积 {volume} 方块），场地内可以自由建造。");
        defaults.put("admin.protect-added", "&a已为 {team} 添加保护区 #{index}。");
        defaults.put("admin.region-cleared", "&e已清空 {team} 的 {type}。");
        defaults.put("admin.saved", "&a地图 &e{id} &a已保存。");
        defaults.put("admin.restored", "&a已还原 &e{count} &a个方块。");
        defaults.put("admin.npc-created", "&a已创建 NPC &e{id}&a，右键打开菜单。");
        defaults.put("admin.npc-removed", "&e已删除 NPC &f{id}&e。");
        defaults.put("admin.npc-missing", "&cNPC &e{id} &c不存在。");
        defaults.put("admin.npc-list", "&7NPC: &f{list}");
        defaults.put("admin.npc-usage", "&e用法: /bridge admin npc create <menu|join:1v1> [名字]");
        defaults.put("admin.no-arena-world", "&c你当前不在任何地图世界，无法设置这些点。");
        defaults.put("admin.not-ready", "&c地图 &e{id} &c还没配置完整(需要等待点 + 两边各一个出生点、基地保护区、传送门，以及游戏场地)。");
        defaults.put("admin.started", "&a已强制开始地图 &e{id}&a。");
        defaults.put("admin.stopped", "&e已强制结束地图 &f{id}&e。");
        defaults.put("admin.no-players", "&c当前没有玩家在 &e{format} &c队列里排队。");
        defaults.put("admin.no-match", "&c当前没有正在进行的比赛。");
        defaults.put("admin.lobby-set", "&a大厅出生点已设置。");
        defaults.put("admin.in-match", "&c该玩家正在比赛中。");

        // 帮助
        defaults.put("help", Arrays.asList(
                "&b&l战桥 The Bridge &7v1.0",
                "&e/bridge join [1v1|2v2|4v4] &7- 加入队列",
                "&e/bridge leave &7- 离开队列/比赛",
                "&e/bridge lobby &7- 返回战桥大厅",
                "&e/hub &7- 返回起床大厅（默认大厅）",
                "&e/bw lobby &7- 返回起床大厅（起床插件命令）",
                "&e/bridge team <红|蓝> &7- 选择队伍",
                "&e/bridge menu &7- 打开模式菜单",
                "&e/bridge spectate &7- 观战进行中的对局",
                "&e/bridge kit [reset] &7- 编辑开局默认物品栏的位置",
                "&e/bridge stats [玩家] &7- 查看战绩",
                "&e/bridge top &7- 排行榜",
                "&e/bridge admin ... &7- 管理员命令",
                "&7提示：大厅里右击 NPC 也能打开菜单。"
        ));
        defaults.put("admin.no-permission-hint", "&c需要管理员权限 &e/bridge admin");
        defaults.put("admin.bad-args", "&c参数不正确，输入 &e/bridge admin &c查看用法。");
        defaults.put("admin.format-unknown", "&c未知的模式 &e{format}&c，可用: 1v1 / 2v2 / 4v4。");
        defaults.put("admin.arena-not-selected", "&c请先选择地图: &e/bridge admin create <id> &c或 &e/bridge admin select <id>");
        defaults.put("admin.arena-world-mismatch", "&c选区不在该地图的世界里。");
        defaults.put("admin.selected", "&a当前编辑地图: &e{id}");
        defaults.put("admin.wait-set", "&a已设置等待出生点。");
        defaults.put("admin.spectate-set", "&a已设置观战点。");
        defaults.put("admin.miny-set", "&a地图最低高度(掉出地图判定)已设为 &e{y}&a。");
        defaults.put("admin.setup-enter", "&a已进入地图配置模式 &7(地图: {arena})&a。快捷栏 5 个道具右键使用: &f等待出生点 / 队伍设置 / 选区工具 / 保存 / 退出&7。");
        defaults.put("admin.setup-exit", "&e已退出配置模式，物品栏已恢复。");
        defaults.put("admin.setup-inactive", "&7你当前不在配置模式。");
        defaults.put("admin.setup-team", "&e当前队伍: {team}");
        defaults.put("admin.setup-wand-hint", "&e选区工具: 左键 = 点1(你脚下)，右键 = 点2(你脚下)，然后打开队伍设置菜单应用选区。");
        defaults.put("admin.setup-no-arena", "&7当前没有选中地图，先用 &e/bridge admin create <id> &7或 &e/bridge admin select <id> &7选一张。");
        defaults.put("game.command-blocked", "&c比赛中不能使用这个命令，用 &e/bridge leave &c可以离开。");
    }
}
