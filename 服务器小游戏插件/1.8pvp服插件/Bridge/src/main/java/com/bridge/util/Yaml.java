package com.bridge.util;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;

/**
 * 固定使用 UTF-8 读写 YAML。
 * <p>
 * 1.8.8 的服务端默认用系统编码(java 默认编码，中文 Windows 是 GBK)读取配置，
 * 这会把 UTF-8 的中文注释/文本读成乱码，所以插件内部的配置文件都走这里。
 */
public final class Yaml {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private Yaml() {
    }

    /** 读取文件，不存在时返回空配置。 */
    public static YamlConfiguration load(File file) {
        YamlConfiguration config = new YamlConfiguration();
        if (file == null || !file.exists() || file.length() == 0) {
            return config;
        }
        Reader reader = null;
        try {
            reader = new InputStreamReader(new FileInputStream(file), UTF8);
            config.load(reader);
        } catch (IOException e) {
            warn(file, e);
        } catch (InvalidConfigurationException e) {
            warn(file, e);
        } finally {
            close(reader);
        }
        return config;
    }

    /** 读取插件 jar 内自带的资源(UTF-8)。 */
    public static YamlConfiguration loadResource(Plugin plugin, String path) {
        YamlConfiguration config = new YamlConfiguration();
        Reader reader = null;
        try {
            java.io.InputStream stream = plugin.getResource(path);
            if (stream == null) {
                return config;
            }
            reader = new InputStreamReader(stream, UTF8);
            config.load(reader);
        } catch (IOException e) {
            warn(null, e);
        } catch (InvalidConfigurationException e) {
            warn(null, e);
        } finally {
            close(reader);
        }
        return config;
    }

    /**
     * 以 UTF-8 保存，并且用 SnakeYAML 直接输出(允许中文、不折行)，
     * 这样服主打开文件看到的就是中文，而不是 Unicode 转义。
     */
    public static void save(FileConfiguration config, File file) {
        if (config == null || file == null) {
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(file), UTF8);
            writer.write(dump(config));
        } catch (IOException e) {
            warn(file, e);
        } finally {
            close(writer);
        }
    }

    private static String dump(FileConfiguration config) {
        try {
            org.yaml.snakeyaml.DumperOptions options = new org.yaml.snakeyaml.DumperOptions();
            options.setDefaultFlowStyle(org.yaml.snakeyaml.DumperOptions.FlowStyle.BLOCK);
            options.setAllowUnicode(true);
            options.setWidth(100000);
            options.setIndent(2);
            options.setPrettyFlow(true);
            org.yaml.snakeyaml.Yaml yaml = new org.yaml.snakeyaml.Yaml(options);
            return yaml.dump(toPlain(config));
        } catch (Throwable t) {
            // 极少数环境没有 snakeyaml 时退回 Bukkit 自己的输出
            return config.saveToString();
        }
    }

    private static java.util.Map<String, Object> toPlain(org.bukkit.configuration.ConfigurationSection section) {
        java.util.Map<String, Object> map = new java.util.LinkedHashMap<String, Object>();
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            if (value instanceof org.bukkit.configuration.ConfigurationSection) {
                map.put(key, toPlain((org.bukkit.configuration.ConfigurationSection) value));
            } else {
                map.put(key, value);
            }
        }
        return map;
    }

    /**
     * 让 Bukkit 输出的 YAML 更“人能读”：
     * 1) 合并长文本折行时行尾的反斜杠；
     * 2) 把 Unicode 转义(反斜杠 u 加 4 位十六进制)和十六进制转义(反斜杠 x 加 2 位)还原成字符。
     */
    private static String unescape(String text) {
        StringBuilder joined = new StringBuilder(text.length());
        String[] lines = text.split("\n", -1);
        boolean folding = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i == lines.length - 1 && line.isEmpty() && !folding) {
                break;
            }
            if (folding) {
                joined.append(line.trim());
            } else {
                joined.append(line);
            }
            if (joined.length() > 0 && joined.charAt(joined.length() - 1) == '\\') {
                joined.setLength(joined.length() - 1);
                folding = true;
            } else {
                joined.append('\n');
                folding = false;
            }
        }
        text = joined.toString();

        StringBuilder builder = new StringBuilder(text.length());
        int index = 0;
        while (index < text.length()) {
            char c = text.charAt(index);
            if (c == '\\' && index + 1 < text.length()) {
                char next = text.charAt(index + 1);
                if (next == '\\') {
                    builder.append('\\');
                    index += 2;
                    continue;
                }
                if (next == 'u' && index + 5 < text.length()) {
                    Integer code = parseHex(text.substring(index + 2, index + 6));
                    if (code != null) {
                        builder.append((char) code.intValue());
                        index += 6;
                        continue;
                    }
                }
                if (next == 'x' && index + 3 < text.length()) {
                    Integer code = parseHex(text.substring(index + 2, index + 4));
                    if (code != null) {
                        builder.append((char) code.intValue());
                        index += 4;
                        continue;
                    }
                }
            }
            builder.append(c);
            index++;
        }
        return builder.toString();
    }

    private static Integer parseHex(String hex) {
        try {
            return Integer.valueOf(Integer.parseInt(hex, 16));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void warn(File file, Exception e) {
        org.bukkit.Bukkit.getLogger().warning("[Bridge] 读写配置文件失败 " + (file == null ? "资源" : file.getName())
                + ": " + e.getMessage());
    }

    private static void close(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }
}
