package com.lobbytoys;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 主城钢琴：坐在登记的楼梯（同时登记成椅子）上，
 * 快捷栏 1-8 弹 C4 Do ~ C5 Do，弹完强制切到第 9 格（复位槽，方便连按同一个键）；
 * A/D 降/升八度，按住 W/S 整体升/降半音；右键脚下的琴键方块切换音色，Shift 起身。
 * 音色按钢琴方块保存，八度/移调按玩家保存（每次坐下重置 C4、0 半音）。
 */
public final class PianoManager {

    /** 一种音色。id 会写进 pianos.yml，已有 id 不要改名；soundId 是资源包/原版的 sound event。 */
    public record Timbre(String id, String name, String soundId) {
    }

    /**
     * 右键循环的顺序：钢琴 → 哈基米 → 其余旋律音色 → 打击乐。
     * 原版 id 用 {@code minecraft:block.note_block.*}；哈基米需要 LobbyToys 资源包。
     */
    private static final List<Timbre> TIMBRES = List.of(
            new Timbre("harp", "钢琴", "minecraft:block.note_block.harp"),
            // 自定义音色：资源包 assets/lobbytoys/sounds/hachimi.ogg；放在第二位，默认钢琴右键一次即可切到
            new Timbre("hachimi", "哈基米", "lobbytoys:hachimi"),
            new Timbre("bass", "贝斯", "minecraft:block.note_block.bass"),
            new Timbre("bell", "钟", "minecraft:block.note_block.bell"),
            new Timbre("chime", "风铃", "minecraft:block.note_block.chime"),
            new Timbre("flute", "长笛", "minecraft:block.note_block.flute"),
            new Timbre("guitar", "吉他", "minecraft:block.note_block.guitar"),
            new Timbre("xylophone", "木琴", "minecraft:block.note_block.xylophone"),
            new Timbre("iron_xylophone", "铁木琴", "minecraft:block.note_block.iron_xylophone"),
            new Timbre("cow_bell", "牛铃", "minecraft:block.note_block.cow_bell"),
            new Timbre("didgeridoo", "迪吉里杜管", "minecraft:block.note_block.didgeridoo"),
            new Timbre("bit", "方波", "minecraft:block.note_block.bit"),
            new Timbre("banjo", "班卓琴", "minecraft:block.note_block.banjo"),
            new Timbre("pling", "电钢琴", "minecraft:block.note_block.pling"),
            new Timbre("trumpet", "小号", "minecraft:block.note_block.trumpet"),
            new Timbre("basedrum", "大鼓", "minecraft:block.note_block.basedrum"),
            new Timbre("snare", "小军鼓", "minecraft:block.note_block.snare"),
            new Timbre("hat", "鼓点", "minecraft:block.note_block.hat")
    );

    /** 快捷栏 1-8 对应的唱名：C4 Do ... C5 Do。 */
    private static final String[] SOLFEGE = {"Do", "Re", "Mi", "Fa", "Sol", "La", "Si", "Do"};
    /** 音符盒 note 6 = C4（note 0 是 F#3，所以 C4 的 pitch = 0.5 * 2^(6/12)）。 */
    private static final int C4_NOTE = 6;
    private static final int DEFAULT_OCTAVE = 4;
    private static final int HACHIMI_DEFAULT_OCTAVE = 5;
    /** 弹完一个音后强制切换到的槽位（0-8）：8 = 第 9 格，作为连按用的“复位槽”。 */
    public static final int RESET_SLOT = 8;

    /** 大调/小调音阶相对根音的半音数；最后一个是高八度的 Do。 */
    private static final int[] MAJOR_STEPS = {0, 2, 4, 5, 7, 9, 11, 12};
    private static final int[] MINOR_STEPS = {0, 2, 3, 5, 7, 8, 10, 12};

    /** 12 个根音（含升/降号），菜单和动作栏共用。 */
    public static final String[] KEY_NAMES = {
            "C", "C#/Db", "D", "D#/Eb", "E", "F",
            "F#/Gb", "G", "G#/Ab", "A", "A#/Bb", "B"
    };

    private static final NamespacedKey HUB_MENU_KEY = new NamespacedKey("gamehub", "menu-item");
    private static final NamespacedKey TOY_KEY = new NamespacedKey("lobbytoys", "toy-id");
    private static final NamespacedKey LEGACY_TOY_KEY = new NamespacedKey("lobbytoys", "clone-toy");

    private final NamespacedKey pianoMenuKey;
    private final Map<UUID, Integer> keyRoots = new HashMap<>();
    private final Map<UUID, Boolean> minors = new HashMap<>();
    /** 每个玩家当前音色的基准八度：普通 C4，哈基米 C5。 */
    private final Map<UUID, Integer> baseOctaves = new HashMap<>();
    /** 坐下时从背包拿出来的菜单/玩具/第 9 格物品，起身时原样放回。 */
    private final Map<UUID, Map<Integer, ItemStack>> savedInventories = new HashMap<>();

    private final LobbyToysPlugin plugin;
    private final ChairManager chairs;
    private final PianoRegistry registry;
    private final HachimiLyrics hachimiLyrics;
    /** 玩家上一次的运动键状态，用于识别 W/S/A/D 的按下/松开。 */
    private final Map<UUID, InputState> inputs = new HashMap<>();
    /** 每个玩家当前哈基米歌词的最后一个音节（马尔科夫上下文）。 */
    private final Map<UUID, String> hachimiLast = new HashMap<>();
    /** 每个玩家最后一次实际播放的 sound id，`/lobbytoys debug` 用。 */
    private final Map<UUID, String> lastSounds = new HashMap<>();

    private record InputState(boolean forward, boolean backward, boolean left, boolean right) {
        static final InputState NONE = new InputState(false, false, false, false);
    }

    public PianoManager(LobbyToysPlugin plugin, ChairManager chairs) {
        this.plugin = plugin;
        this.chairs = chairs;
        this.registry = new PianoRegistry(plugin);
        this.hachimiLyrics = new HachimiLyrics(plugin);
        this.pianoMenuKey = new NamespacedKey(plugin, "piano-menu");
    }

    public PianoRegistry registry() {
        return registry;
    }

    public boolean isEnabled() {
        return plugin.settings().pianoEnabled && plugin.settings().chairsEnabled;
    }

    public boolean isPiano(Block block) {
        return block != null && registry.isPiano(block);
    }

    public List<Timbre> timbres() {
        return TIMBRES;
    }

    /** 12 个根音 + 大/小调的可读名称。 */
    public static String keyLabel(int root, boolean minor) {
        int index = Math.max(0, Math.min(KEY_NAMES.length - 1, root));
        return KEY_NAMES[index] + (minor ? " 小调" : " 大调");
    }

    public int keyRootOf(Player player) {
        return keyRoots.getOrDefault(player.getUniqueId(), 0);
    }

    public boolean isMinor(Player player) {
        return minors.getOrDefault(player.getUniqueId(), false);
    }

    /** 菜单点调式：只影响当前玩家的钢琴音阶。 */
    public void setKey(Player player, int root, boolean minor) {
        keyRoots.put(player.getUniqueId(), Math.max(0, Math.min(11, root)));
        minors.put(player.getUniqueId(), minor);
    }

    /** 菜单点音色；切换哈基米/离开哈基米时清空马尔科夫上下文。 */
    public void setInstrument(Player player, Block block, String id) {
        if (block == null || !registry.isPiano(block)) {
            return;
        }
        registry.setInstrument(block, id);
        if (HachimiLyrics.TIMBRE_ID.equalsIgnoreCase(id)) {
            plugin.getLogger().info("[piano] " + player.getName() + " 切换哈基米 @ "
                    + block.getWorld().getName() + ";" + block.getX() + ";" + block.getY() + ";" + block.getZ());
        }
        baseOctaves.put(player.getUniqueId(),
                HachimiLyrics.TIMBRE_ID.equalsIgnoreCase(id) ? HACHIMI_DEFAULT_OCTAVE : DEFAULT_OCTAVE);
        hachimiLast.remove(player.getUniqueId());
    }

    public boolean hasInventorySession(Player player) {
        return savedInventories.containsKey(player.getUniqueId());
    }

    /** 第 9 格的钢琴菜单物品。 */
    public ItemStack createMenu() {
        ItemStack stack = new ItemStack(Material.JUKEBOX);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&6钢琴菜单 &7(右键打开)")));
            meta.lore(List.of(
                    Chat.noItalic(Chat.color("&7切换音色、调式")),
                    Chat.noItalic(Chat.color("&8坐下时自动替换第 9 格"))));
            meta.getPersistentDataContainer().set(pianoMenuKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public boolean isPianoMenuItem(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer()
                .has(pianoMenuKey, PersistentDataType.BYTE);
    }

    private static boolean isHubMenuItem(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer()
                .has(HUB_MENU_KEY, PersistentDataType.BYTE);
    }

    private static boolean isToyItem(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return false;
        }
        var pdc = stack.getItemMeta().getPersistentDataContainer();
        return pdc.has(TOY_KEY, PersistentDataType.STRING)
                || pdc.has(TOY_KEY, PersistentDataType.BYTE)
                || pdc.has(LEGACY_TOY_KEY, PersistentDataType.BYTE);
    }

    /**
     * 管理员：把正在看的楼梯登记成钢琴（同时登记成椅子），再执行一次则取消钢琴（椅子保留）。
     *
     * @return true = 新登记，false = 取消 / 失败
     */
    public boolean toggle(Player player, Block block) {
        if (registry.isPiano(block)) {
            registry.remove(block);
            Chat.send(player, "&7已取消这架钢琴（椅子保留，仍可正常坐）。");
            return false;
        }
        if (!block.getType().name().endsWith("_STAIRS")) {
            Chat.send(player, "&c钢琴只能登记在楼梯方块上。");
            return false;
        }
        if (!plugin.settings().chairsEnabled) {
            Chat.send(player, "&c椅子功能已关闭（chairs.enabled），钢琴无法使用。");
            return false;
        }
        if (!chairs.registry().isChair(block)) {
            chairs.registry().toggle(block, player.getLocation().getYaw());
        }
        registry.add(block, TIMBRES.get(0).id());
        Chat.send(player, "&a已登记钢琴：&f" + block.getType().name()
                + " &7（同时登记成椅子）。玩家空手右键坐下：1-8 弹奏，A/D 八度，W/S 移调，第 9 格钢琴菜单。");
        return true;
    }

    /** 玩家是不是正坐在一架钢琴上；是则返回琴键方块（脚下那块楼梯）。 */
    public Block pianoSeat(Player player) {
        if (!isEnabled() || !chairs.isSitting(player)) {
            return null;
        }
        ChairManager.SeatInfo seat = chairs.seatOf(player);
        if (seat == null || !registry.isPiano(seat.block())) {
            return null;
        }
        return seat.block();
    }

    /** 成功坐到钢琴上：收走菜单/玩具，第 9 格换成钢琴菜单，并给操作提示。 */
    public void onSit(Player player, Block block) {
        if (!isEnabled() || !registry.isPiano(block)) {
            return;
        }
        UUID id = player.getUniqueId();
        if (savedInventories.containsKey(id)) {
            restoreInventory(player);
        }
        inputs.remove(id);
        hachimiLast.remove(id);
        lastSounds.remove(id);
        keyRoots.put(id, 0);
        minors.put(id, false);
        baseOctaves.put(id, defaultOctaveFor(timbreOf(block)));
        saveAndClear(player);
        player.getInventory().setItem(RESET_SLOT, createMenu());
        // 第 9 格是复位槽：坐下先切过去，保证第一次按 1-8 都是“指针变化”
        if (player.getInventory().getHeldItemSlot() != RESET_SLOT) {
            player.getInventory().setHeldItemSlot(RESET_SLOT);
        }
        String message = plugin.settings().pianoMessage;
        if (message != null && !message.isEmpty()) {
            Chat.actionBar(player, message);
        }
    }

    /**
     * 把主城菜单、玩具和第 9 格原物品收进快照；其他物品不动。
     * 第 9 格无论是什么都收走（可能是玩具/菜单/空），起身时原样放回。
     */
    private void saveAndClear(Player player) {
        var inventory = player.getInventory();
        Map<Integer, ItemStack> saved = new LinkedHashMap<>();
        for (int slot = 0; slot <= 35; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) {
                continue;
            }
            if (isPianoMenuItem(item)) {
                inventory.setItem(slot, null);
                continue;
            }
            if (slot == RESET_SLOT || isHubMenuItem(item) || isToyItem(item)) {
                saved.put(slot, item.clone());
                inventory.setItem(slot, null);
            }
        }
        savedInventories.put(player.getUniqueId(), saved);
    }

    /** 起身：移除钢琴菜单，把坐下时收走的物品放回原槽位。 */
    public void restoreInventory(Player player) {
        Map<Integer, ItemStack> saved = savedInventories.remove(player.getUniqueId());
        if (saved == null) {
            return;
        }
        var inventory = player.getInventory();
        for (int slot = 0; slot <= 35; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null) {
                continue;
            }
            if (isPianoMenuItem(item) || isHubMenuItem(item) || isToyItem(item)) {
                inventory.setItem(slot, null);
            }
        }
        for (Map.Entry<Integer, ItemStack> entry : saved.entrySet()) {
            inventory.setItem(entry.getKey(), entry.getValue());
        }
    }

    /** 起身/被传送/下线：关掉菜单、恢复背包、清运行时状态。 */
    public void onStand(Player player) {
        if (PianoMenu.isOpen(player)) {
            player.closeInventory();
        }
        restoreInventory(player);
        UUID id = player.getUniqueId();
        inputs.remove(id);
        hachimiLast.remove(id);
        lastSounds.remove(id);
        keyRoots.remove(id);
        minors.remove(id);
        baseOctaves.remove(id);
    }

    public void onQuit(Player player) {
        onStand(player);
        forget(player);
    }

    /** 插件关闭：把所有还坐着的玩家背包恢复。 */
    public void restoreAll() {
        for (UUID id : new ArrayList<>(savedInventories.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                restoreInventory(player);
            }
        }
    }

    /**
     * 快捷栏 1-8：弹一个音。
     * 指针复位不在这里做：Paper 的 handleSetCarriedItem 是「先发 PlayerItemHeldEvent、后写新槽位」，
     * 在事件里 setHeldItemSlot 会被随后的 setSelectedSlot 覆盖；由 PianoListener 取消事件来完成复位。
     */
    public void play(Player player, int slot) {
        Block seat = pianoSeat(player);
        if (seat == null) {
            return;
        }
        int index = Math.max(0, Math.min(SOLFEGE.length - 1, slot));
        int note = noteOf(index, octaveOf(player), transposeOf(player),
                keyRootOf(player), isMinor(player));
        float pitch = notePitch(note);
        Timbre timbre = timbreOf(seat);
        String soundId = timbre.soundId();
        if (HachimiLyrics.TIMBRE_ID.equals(timbre.id())) {
            // 哈基米：每个音符用马尔科夫链从上一个音节抽下一个音节
            String syllable = hachimiLyrics.next(hachimiLast.get(player.getUniqueId()));
            if (syllable != null) {
                hachimiLast.put(player.getUniqueId(), syllable);
                int midi = Math.max(47, Math.min(96, note + 54));
                String custom = HachimiLyrics.soundId(syllable, midi);
                if (custom != null) {
                    soundId = custom;
                    // 预渲染样本已接近目标音高，仅做每音节 < ±1.5% 的微调
                    pitch = HachimiLyrics.finePitch(syllable);
                } else {
                    soundId = "minecraft:block.note_block.harp";
                }
            } else {
                soundId = "minecraft:block.note_block.harp";
            }
        }
        // 在琴键上方发声：附近玩家都能听到；字符串 id 支持资源包自定义音色。
        // 逐个玩家发送，避免 World#playSound(String) 对未注册自定义音效的解析差异。
        Location soundLocation = soundLocation(seat);
        float volume = (float) plugin.settings().pianoVolume;
        if (HachimiLyrics.TIMBRE_ID.equals(timbre.id())) {
            // 采样本身比音符盒轻，哈基米稍微补一点音量
            volume = Math.min(4.0f, volume * 1.8f);
        }
        lastSounds.put(player.getUniqueId(), soundId);
        for (Player listener : seat.getWorld().getPlayers()) {
            if (listener.getLocation().distanceSquared(soundLocation) <= 64.0 * 64.0) {
                listener.playSound(soundLocation, soundId, SoundCategory.RECORDS, volume, pitch);
            }
        }
    }

    /**
     * 运动键输入（W/A/S/D）。四个键都是“按住才生效”的修饰，松开立即回默认：
     * W = +1 半音、S = -1 半音、A = 降一个八度、D = 升一个八度；同时按住相反的键则抵消。
     * 音高在每次 play() 时按当前按住状态计算。
     */
    public void onInput(Player player, Input input) {
        UUID id = player.getUniqueId();
        InputState previous = inputs.put(id, new InputState(
                input.isForward(), input.isBackward(), input.isLeft(), input.isRight()));
        if (!isEnabled() || pianoSeat(player) == null) {
            return;
        }
        if (previous == null) {
            previous = InputState.NONE;
        }
        boolean modifierChanged = input.isForward() != previous.forward()
                || input.isBackward() != previous.backward()
                || input.isLeft() != previous.left()
                || input.isRight() != previous.right();
        if (modifierChanged) {
            Chat.actionBar(player, "&d八度 &8· &f" + noteName(octaveOf(player))
                    + " &8· &7移调 &f" + signed(transposeOf(player)) + " &7半音");
        }
    }

    /** `/lobbytoys debug` 用：当前是否坐在钢琴上、八度/移调、正在按住的运动键。 */
    public String describe(Player player) {
        Block seat = pianoSeat(player);
        if (seat == null) {
            return "未坐";
        }
        InputState state = inputs.get(player.getUniqueId());
        String keys = "";
        if (state != null) {
            if (state.forward()) {
                keys += "W";
            }
            if (state.backward()) {
                keys += "S";
            }
            if (state.left()) {
                keys += "A";
            }
            if (state.right()) {
                keys += "D";
            }
        }
        if (keys.isEmpty()) {
            keys = "无";
        }
        String last = hachimiLast.get(player.getUniqueId());
        String lastSound = lastSounds.get(player.getUniqueId());
        return "坐 " + noteName(octaveOf(player)) + " · " + keyLabel(keyRootOf(player), isMinor(player))
                + " · 音色 " + timbreOf(seat).id() + " · 移调 " + signed(transposeOf(player))
                + " · 按住 " + keys + (last == null ? "" : " · 歌词 " + last)
                + (lastSound == null ? "" : " · 发声 " + lastSound);
    }

    /** 右键琴键：切换到下一种音色（保存到 pianos.yml，所有坐这架琴的人共用）。 */
    public void cycleInstrument(Player player, Block block) {
        Timbre current = timbreOf(block);
        int index = TIMBRES.indexOf(current);
        Timbre next = TIMBRES.get((index + 1) % TIMBRES.size());
        setInstrument(player, block, next.id());
        int display = TIMBRES.indexOf(next) + 1;
        Chat.actionBar(player, "&d音色 &8· &f" + next.name() + " &7(" + display + "/" + TIMBRES.size() + ")");
        block.getWorld().playSound(soundLocation(block), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER,
                0.5f, 1.5f);
    }

    /** 椅子被取消登记 / 被拆掉时同步移除钢琴，避免留下“幽灵琴”。 */
    public void remove(Block block) {
        registry.remove(block);
    }

    /** 玩家下线时清掉运行时状态（背包恢复由 onQuit 先做）。 */
    public void forget(Player player) {
        UUID id = player.getUniqueId();
        inputs.remove(id);
        hachimiLast.remove(id);
        lastSounds.remove(id);
        keyRoots.remove(id);
        minors.remove(id);
        baseOctaves.remove(id);
    }

    public void shutdown() {
        restoreAll();
        inputs.clear();
        hachimiLast.clear();
        lastSounds.clear();
        keyRoots.clear();
        minors.clear();
        baseOctaves.clear();
        savedInventories.clear();
    }

    private Timbre timbreOf(Block block) {
        String id = registry.instrumentOf(block);
        if (id != null) {
            for (Timbre timbre : TIMBRES) {
                if (timbre.id().equalsIgnoreCase(id)) {
                    return timbre;
                }
            }
        }
        return TIMBRES.get(0);
    }

    /** A 按住 = 降一个八度，D 按住 = 升一个八度，同时按住 = 0；松开立即回当前音色基准八度。 */
    private int octaveOf(Player player) {
        InputState state = inputs.get(player.getUniqueId());
        int offset = 0;
        if (state != null) {
            if (state.left()) {
                offset -= 1;
            }
            if (state.right()) {
                offset += 1;
            }
        }
        int base = baseOctaveOf(player);
        // 基准八度上下各一个，再受配置范围限制：
        // 普通 C4 → C3/C5；哈基米 C5 → C4/C6（需要 piano.max-octave >= 6）。
        int low = Math.max(base - 1, plugin.settings().pianoMinOctave);
        int high = Math.min(base + 1, plugin.settings().pianoMaxOctave);
        if (high < low) {
            return base;
        }
        return Math.max(low, Math.min(high, base + offset));
    }

    private int baseOctaveOf(Player player) {
        Integer base = baseOctaves.get(player.getUniqueId());
        if (base != null) {
            return base;
        }
        Block seat = pianoSeat(player);
        Timbre timbre = seat == null ? TIMBRES.get(0) : timbreOf(seat);
        return defaultOctaveFor(timbre);
    }

    private static int defaultOctaveFor(Timbre timbre) {
        return HachimiLyrics.TIMBRE_ID.equalsIgnoreCase(timbre.id())
                ? HACHIMI_DEFAULT_OCTAVE : DEFAULT_OCTAVE;
    }

    /** W 按住 = +1 半音，S 按住 = -1 半音，同时按住 = 0；松开立即回 0。 */
    private int transposeOf(Player player) {
        InputState state = inputs.get(player.getUniqueId());
        if (state == null) {
            return 0;
        }
        int transpose = 0;
        if (state.forward()) {
            transpose += 1;
        }
        if (state.backward()) {
            transpose -= 1;
        }
        return transpose;
    }

    /**
     * 音符盒音高：C4 = 0.7071，每升一个半音乘 2^(1/12)。
     * 八度 3 的低音和八度 5 的高音会超出原版音符盒的 0.5-2.0 范围，
     * 但仍能正常播放（客户端按这个 pitch 移调），只是音色会更高/更低。
     */
    private static float notePitch(int note) {
        float result = (float) (0.5 * Math.pow(2.0, note / 12.0));
        // 客户端只接受 0.5-2.0；高把位/高根音超出范围会直接没声音，这里钳制。
        return Math.max(0.5f, Math.min(2.0f, result));
    }

    private static int noteOf(int index, int octave, int transpose, int root, boolean minor) {
        int[] steps = minor ? MINOR_STEPS : MAJOR_STEPS;
        return C4_NOTE + root + steps[index] + (octave - DEFAULT_OCTAVE) * 12 + transpose;
    }

    /** C4 / C3 / C5 这样的八度名。 */
    private static String noteName(int octave) {
        return "C" + octave;
    }

    /** +2 / -3 / 0 这样的带号文本。 */
    private static String signed(int value) {
        return value > 0 ? "+" + value : String.valueOf(value);
    }

    private static Location soundLocation(Block block) {
        return block.getLocation().add(0.5, 1.0, 0.5);
    }
}
