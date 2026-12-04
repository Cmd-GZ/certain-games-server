package com.lobbytoys;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 哈基米歌词生成：一阶字符马尔科夫链。
 * 移植自 hachimi-automaton 的 {@code hachimi/markov.py} 和
 * {@code models/character_markov/哈基米.json}；空上下文时均匀随机取起点，
 * 之后按转移概率采样下一个音节。
 */
final class HachimiLyrics {

    static final String TIMBRE_ID = "hachimi";

    /** 模型里的 15 个音节：哈基米摸南北绿豆阿西噶呀库那路。 */
    private static final List<String> ALL = List.of(
            "\u54c8", "\u57fa", "\u7c73", "\u6478", "\u5357",
            "\u5317", "\u7eff", "\u8c46", "\u963f", "\u897f",
            "\u5676", "\u5440", "\u5e93", "\u90a3", "\u8def");

    /** 中文音节 → 资源包音效后缀，对应 {@code lobbytoys:hachimi_<pinyin>}。 */
    private static final Map<String, String> PINYIN = Map.ofEntries(
            Map.entry("\u54c8", "ha"),
            Map.entry("\u57fa", "ji"),
            Map.entry("\u7c73", "mi"),
            Map.entry("\u6478", "mo"),
            Map.entry("\u5357", "nan"),
            Map.entry("\u5317", "bei"),
            Map.entry("\u7eff", "lv"),
            Map.entry("\u8c46", "dou"),
            Map.entry("\u963f", "a"),
            Map.entry("\u897f", "xi"),
            Map.entry("\u5676", "ga"),
            Map.entry("\u5440", "ya"),
            Map.entry("\u5e93", "ku"),
            Map.entry("\u90a3", "na"),
            Map.entry("\u8def", "lu")
    );

    /**
     * 每个采样自己的基频（Hz，取中位数）。15 个音节不是同一音高录的，
     * 播放时必须用 target / baseF0 逐个补偿，否则旋律不会按音阶走。
     */
    private static final Map<String, Double> BASE_F0 = Map.ofEntries(
            Map.entry("\u54c8", 493.0),
            Map.entry("\u57fa", 410.0),
            Map.entry("\u7c73", 353.0),
            Map.entry("\u6478", 621.0),
            Map.entry("\u5357", 548.0),
            Map.entry("\u5317", 360.0),
            Map.entry("\u7eff", 428.0),
            Map.entry("\u8c46", 548.0),
            Map.entry("\u963f", 433.0),
            Map.entry("\u897f", 360.0),
            Map.entry("\u5676", 286.0),
            Map.entry("\u5440", 517.0),
            Map.entry("\u5e93", 558.0),
            Map.entry("\u90a3", 501.0),
            Map.entry("\u8def", 723.0)
    );

    /** 上一个音节 → 下一个音节的概率。 */
    private final Map<String, Map<String, Double>> transitions = new LinkedHashMap<>();
    private final List<String> states = new ArrayList<>();

    HachimiLyrics(LobbyToysPlugin plugin) {
        try (InputStream in = plugin.getResource("hachimi-markov.json")) {
            if (in == null) {
                throw new IllegalStateException("缺少 hachimi-markov.json");
            }
            JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                String from = entry.getKey();
                states.add(from);
                Map<String, Double> next = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> n : entry.getValue().getAsJsonObject().entrySet()) {
                    next.put(n.getKey(), n.getValue().getAsDouble());
                }
                transitions.put(from, next);
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("哈基米马尔科夫模型加载失败：" + ex.getMessage());
        }
        if (states.isEmpty()) {
            states.addAll(ALL);
        }
    }

    boolean isReady() {
        return !transitions.isEmpty();
    }

    /**
     * 根据上一个音节抽下一个；空上下文/未知上下文从全部状态均匀随机，
     * 和仓里的 {@code MarkovModel.sample()} 行为一致。
     */
    String next(String previous) {
        String current = previous;
        if (current == null || !transitions.containsKey(current)) {
            current = randomState();
        }
        Map<String, Double> next = transitions.get(current);
        if (next == null || next.isEmpty()) {
            return randomState();
        }
        double total = 0.0;
        for (double weight : next.values()) {
            total += weight;
        }
        if (total <= 0.0) {
            return randomState();
        }
        double roll = ThreadLocalRandom.current().nextDouble(total);
        for (Map.Entry<String, Double> entry : next.entrySet()) {
            roll -= entry.getValue();
            if (roll <= 0.0) {
                return entry.getKey();
            }
        }
        return next.keySet().iterator().next();
    }

    /** 预渲染样本在 C4 的实测偏差（音分）对应的微调倍率；播放时叠加在 pitch 上。 */
    private static final Map<String, Float> FINE_PITCH = Map.ofEntries(
            Map.entry("\u54c8", 0.997464f),
            Map.entry("\u57fa", 1.008335f),
            Map.entry("\u7c73", 0.997464f),
            Map.entry("\u6478", 1.002893f),
            Map.entry("\u5357", 0.997464f),
            Map.entry("\u5317", 1.002893f),
            Map.entry("\u7eff", 0.997464f),
            Map.entry("\u8c46", 1.002893f),
            Map.entry("\u963f", 0.997464f),
            Map.entry("\u897f", 0.989262f),
            Map.entry("\u5676", 1.002893f),
            Map.entry("\u5440", 1.002893f),
            Map.entry("\u5e93", 0.997464f),
            Map.entry("\u90a3", 1.000173f),
            Map.entry("\u8def", 1.002893f)
    );

    static float finePitch(String syllable) {
        return FINE_PITCH.getOrDefault(syllable, 1.0f);
    }

    /** 音节 → {@code lobbytoys:hachimi_<pinyin>}；未知返回 null。 */
    static String soundId(String syllable) {
        String pinyin = PINYIN.get(syllable);
        return pinyin == null ? null : "lobbytoys:hachimi_" + pinyin;
    }

    /** 预渲染样本：音节 + MIDI → {@code lobbytoys:hachimi_<pinyin>_<midi>}。 */
    static String soundId(String syllable, int midi) {
        String pinyin = PINYIN.get(syllable);
        return pinyin == null ? null : "lobbytoys:hachimi_" + pinyin + "_" + midi;
    }

    static String pinyin(String syllable) {
        return PINYIN.get(syllable);
    }

    /** 该采样的原始基频；未知音节用 500Hz 兜底。 */
    static double baseF0(String syllable) {
        return BASE_F0.getOrDefault(syllable, 500.0);
    }

    static boolean isKnown(String syllable) {
        return PINYIN.containsKey(syllable);
    }

    private String randomState() {
        return states.get(ThreadLocalRandom.current().nextInt(states.size()));
    }
}
