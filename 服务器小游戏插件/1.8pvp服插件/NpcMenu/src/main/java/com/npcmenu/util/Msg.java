package com.npcmenu.util;

import com.npcmenu.NpcMenuPlugin;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

import java.util.HashMap;
import java.util.Map;

/**
 * 提示信息，全部可在 config.yml 的 messages 节点里改。
 */
public class Msg {

    private static final Map<String, String> DEFAULTS = new HashMap<String, String>();

    static {
        DEFAULTS.put("prefix", "&8[&bNpcMenu&8] &r");
        DEFAULTS.put("no-permission", "&c你没有权限执行此操作。");
        DEFAULTS.put("player-only", "&c该命令只能由玩家执行。");
        DEFAULTS.put("usage", "&7用法: &f{usage}");
        DEFAULTS.put("npc-not-found", "&c找不到 NPC: &f{id}");
        DEFAULTS.put("npc-exists", "&cNPC 已存在: &f{id}");
        DEFAULTS.put("npc-created", "&a已创建 NPC &f{id}&a。");
        DEFAULTS.put("npc-deleted", "&a已删除 NPC &f{id}&a。");
        DEFAULTS.put("npc-teleported", "&a已传送到 NPC &f{id}&a。");
        DEFAULTS.put("npc-moved", "&a已把 NPC &f{id}&a 移动到你的位置。");
        DEFAULTS.put("npc-renamed", "&a已把 NPC &f{id}&a 改名为 &f{name}&a。");
        DEFAULTS.put("npc-name-too-long", "&e名字太长：1.8 客户端头顶最多显示 16 个字符（颜色代码也占位），超出的部分会被截掉。");
        DEFAULTS.put("npc-list-header", "&7===== NPC 列表 ({count}) =====");
        DEFAULTS.put("npc-list-line", "&f- &b{id} &7({world} {x}, {y}, {z}) &8菜单:{menu}");
        DEFAULTS.put("npc-list-empty", "&7还没有 NPC。");
        DEFAULTS.put("menu-not-found", "&c找不到菜单: &f{id}");
        DEFAULTS.put("menu-exists", "&c菜单已存在: &f{id}");
        DEFAULTS.put("menu-created", "&a已创建菜单 &f{id}&a。");
        DEFAULTS.put("menu-deleted", "&a已删除菜单 &f{id}&a。");
        DEFAULTS.put("menu-bound", "&a已把 NPC &f{id}&a 的菜单设为 &f{menu}&a。");
        DEFAULTS.put("menu-unbound", "&a已取消 NPC &f{id}&a 的菜单。");
        DEFAULTS.put("menu-list-header", "&7===== 菜单列表 ({count}) =====");
        DEFAULTS.put("menu-list-line", "&f- &b{id} &7({size} 格, {items} 个道具)");
        DEFAULTS.put("menu-list-empty", "&7还没有菜单。");
        DEFAULTS.put("menu-no-permission", "&c你没有权限打开这个菜单。");
        DEFAULTS.put("skin-fetching", "&7正在获取 &f{name}&7 的皮肤...");
        DEFAULTS.put("skin-fetched", "&a已把 NPC &f{id}&a 的皮肤设为 &f{name}&a。");
        DEFAULTS.put("skin-failed", "&c获取皮肤失败: &f{name}&c。");
        DEFAULTS.put("skin-set", "&a已为 NPC &f{id}&a 设置手动皮肤。");
        DEFAULTS.put("skin-cleared", "&a已清除 NPC &f{id}&a 的皮肤。");
        DEFAULTS.put("input-prompt", "&e请在聊天框输入 &f{what}&e（输入 &fcancel &e取消）:");
        DEFAULTS.put("input-cancelled", "&7已取消输入。");
        DEFAULTS.put("input-timeout", "&7输入超时，已取消。");
        DEFAULTS.put("invalid-number", "&c数字格式不正确。");
        DEFAULTS.put("invalid-material", "&c无效的材质: &f{value}");
        DEFAULTS.put("invalid-sound", "&c无效的音效: &f{value}");
        DEFAULTS.put("invalid-id", "&cID 只能包含字母、数字、下划线和中划线，长度 1-32。");
        DEFAULTS.put("saved", "&a已保存。");
        DEFAULTS.put("reloaded", "&a已重新加载配置、NPC 和菜单。");
        DEFAULTS.put("menu-size-invalid", "&c行数必须是 1-6。");
        DEFAULTS.put("item-added", "&a已在槽位 &f{slot}&a 添加道具。");
        DEFAULTS.put("item-removed", "&a已删除槽位 &f{slot}&a 的道具。");
        DEFAULTS.put("command-added", "&a已添加指令。");
        DEFAULTS.put("command-removed", "&a已删除指令。");
        DEFAULTS.put("click-cooldown", "&7点太快了，请稍后再试。");
        DEFAULTS.put("npc-click-cooldown", "&7请 &f{seconds} &7秒后再点。");
    }

    private final NpcMenuPlugin plugin;
    private final Map<String, String> cache = new HashMap<String, String>();
    private String prefix = "";

    public Msg(NpcMenuPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        cache.clear();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("messages");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                cache.put(key, section.getString(key));
            }
        }
        prefix = Text.color(getString("prefix"));
    }

    private String getString(String key) {
        String value = cache.get(key);
        if (value == null) {
            value = DEFAULTS.get(key);
        }
        return value == null ? key : value;
    }

    public String prefix() {
        return prefix;
    }

    /** 取一条已上色的消息（不含前缀）。 */
    public String raw(String key, String... replacements) {
        String text = Text.color(getString(key));
        return apply(text, replacements);
    }

    /** 发送带前缀的消息。 */
    public void send(CommandSender to, String key, String... replacements) {
        if (to == null) {
            return;
        }
        to.sendMessage(prefix + raw(key, replacements));
    }

    /** 发送原始消息（自动上色）。 */
    public void sendRaw(CommandSender to, String text) {
        if (to == null || text == null) {
            return;
        }
        to.sendMessage(Text.color(text));
    }

    private String apply(String text, String... replacements) {
        if (replacements == null || text == null) {
            return text;
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            if (replacements[i] == null) {
                continue;
            }
            text = text.replace("{" + replacements[i] + "}", replacements[i + 1] == null ? "" : replacements[i + 1]);
        }
        return text;
    }
}
