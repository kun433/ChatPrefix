package com.chatprefix.chat;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

/**
 * 玩家前缀的持久化存储：UUID → 前缀原文（可含颜色代码），落在 config/chatprefix/prefixes.json。
 *
 * <p>Forge 侧没有 Bukkit 的 YamlConfiguration，改用 Gson JSON。底层用 ConcurrentHashMap：
 * 聊天事件可能不在主线程读，指令在主线程写，两侧都要安全。
 */
public final class PrefixStore {

    /**
     * 一条前缀记录；name 只用于回显与查找，不参与匹配逻辑。
     *
     * @param rainbow 彩虹开关（/cp set ... --rainbow）。true 时前缀按彩虹渲染，
     *                原文里不需要写 <rainbow>；与原文里手写的标签是「或」的关系。
     * @param title   当前使用的称号 id（titles.json 里的定义）；null 表示未用称号，
     *                此时显示 prefix。prefix 为空串表示没有手动前缀（只用称号）。
     */
    public record Entry(UUID uuid, String name, String prefix, boolean rainbow, String title) {
    }

    /** JSON 文件结构（与磁盘格式一一对应）。 */
    private static class FileFormat {
        Map<String, PlayerEntry> players = new ConcurrentHashMap<>();
    }

    /** JSON 里的单条记录；key 用 uuid 字符串。 */
    private static class PlayerEntry {
        String name;
        String prefix = "";
        boolean rainbow;
        String title;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final TypeToken<FileFormat> TYPE = TypeToken.get(FileFormat.class);

    private final Path file;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();

    public PrefixStore(Path file) {
        this.file = file;
    }

    /** 从磁盘读取；文件不存在视为空。 */
    public void load() {
        entries.clear();
        if (!Files.isRegularFile(file)) {
            return;
        }
        FileFormat format;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            format = GSON.fromJson(reader, TYPE.getType());
        } catch (Exception ex) {
            return;
        }
        if (format == null || format.players == null) {
            return;
        }
        for (Map.Entry<String, PlayerEntry> item : format.players.entrySet()) {
            UUID uuid = parseUuid(item.getKey());
            PlayerEntry record = item.getValue();
            if (uuid == null || record == null) {
                continue;
            }
            String prefix = record.prefix == null ? "" : record.prefix;
            String title = record.title == null || record.title.isBlank() ? null : record.title;
            // 只有称号、没有手动前缀的记录也要保留
            if (prefix.isBlank() && title == null) {
                continue;
            }
            entries.put(uuid, new Entry(uuid,
                    record.name == null || record.name.isBlank() ? item.getKey() : record.name,
                    prefix, record.rainbow, title));
        }
    }

    /** 全量写回磁盘（量很小，直接同步写）。 */
    public void save() throws IOException {
        FileFormat format = new FileFormat();
        for (Entry entry : all()) {
            PlayerEntry record = new PlayerEntry();
            record.name = entry.name();
            record.prefix = entry.prefix();
            record.rainbow = entry.rainbow();
            record.title = entry.title();
            format.players.put(entry.uuid().toString(), record);
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            GSON.toJson(format, TYPE.getType(), writer);
        }
    }

    public Entry get(UUID uuid) {
        return uuid == null ? null : entries.get(uuid);
    }

    /** 返回前缀原文，未设置返回 null。 */
    public String prefixOf(UUID uuid) {
        Entry entry = get(uuid);
        return entry == null ? null : entry.prefix();
    }

    public void set(UUID uuid, String name, String prefix) {
        set(uuid, name, prefix, false);
    }

    /** /cp set 的写入：直接指定前缀原文，并清掉称号选择（显式覆盖）。 */
    public void set(UUID uuid, String name, String prefix, boolean rainbow) {
        entries.put(uuid, new Entry(uuid, name, prefix, rainbow, null));
    }

    /**
     * 更新当前使用的称号 id（null = 回到手动前缀）。
     * 记录不存在时创建一条只有称号的记录（prefix 为空串）。
     */
    public Entry setTitle(UUID uuid, String name, String titleId) {
        Entry current = entries.get(uuid);
        Entry updated = current == null
                ? new Entry(uuid, name == null ? uuid.toString() : name, "", false, titleId)
                : new Entry(current.uuid(), name != null && !name.isBlank() ? name : current.name(),
                        current.prefix(), current.rainbow(), titleId);
        entries.put(uuid, updated);
        return updated;
    }

    /** 删除并返回被删掉的记录，没有则返回 null。 */
    public Entry remove(UUID uuid) {
        return uuid == null ? null : entries.remove(uuid);
    }

    /** 按玩家名查找（不区分大小写），用于给已离线且不在缓存里的玩家改名或删除。 */
    public Entry findByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        for (Entry entry : entries.values()) {
            if (entry.name() != null && entry.name().equalsIgnoreCase(name)) {
                return entry;
            }
        }
        return null;
    }

    /** 全部记录，按玩家名排序，供 /chatprefix list 使用。 */
    public List<Entry> all() {
        List<Entry> list = new ArrayList<>(entries.values());
        list.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(
                a.name() == null ? "" : a.name(), b.name() == null ? "" : b.name()));
        return list;
    }

    public int size() {
        return entries.size();
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
