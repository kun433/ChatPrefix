package com.chatprefix.title;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * 称号池：op 在 titles.json 里预定义一批称号（支持与前缀相同的全部写法与彩虹标签），
 * 再用指令把称号授权给玩家；玩家在授权范围内自己切换当前使用的称号。
 *
 * <p>称号 id 不区分大小写：内存里统一按小写存放与查找，写进文件时保留小写形式。
 */
public final class TitleStore {

    /** 一个称号的定义；id 为小写。 */
    public record Title(String id, String text, boolean rainbow) {
    }

    /** 一个玩家的授权记录；name 只用于回显。titles 是有序集合，按授权先后排列。 */
    public record Grant(String name, LinkedHashSet<String> titles) {
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** JSON 文件结构（与磁盘格式一一对应）。 */
    private static class FileFormat {
        Map<String, TitleEntry> titles = new LinkedHashMap<>();
        Map<String, GrantEntry> grants = new LinkedHashMap<>();
    }

    private static class TitleEntry {
        String text;
        boolean rainbow;
    }

    private static class GrantEntry {
        String name;
        List<String> titles;
    }

    private final Path file;
    private final Map<String, Title> titles = new ConcurrentHashMap<>();
    private final Map<UUID, Grant> grants = new ConcurrentHashMap<>();

    public TitleStore(Path file) {
        this.file = file;
    }

    /** 从磁盘读取；文件不存在视为空。 */
    public void load() {
        titles.clear();
        grants.clear();
        if (!Files.isRegularFile(file)) {
            return;
        }
        FileFormat format;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            format = GSON.fromJson(reader, FileFormat.class);
        } catch (Exception ex) {
            return;
        }
        if (format == null) {
            return;
        }
        if (format.titles != null) {
            for (Map.Entry<String, TitleEntry> item : format.titles.entrySet()) {
                TitleEntry entry = item.getValue();
                if (entry == null || entry.text == null || entry.text.isBlank()) {
                    continue;
                }
                String key = item.getKey().toLowerCase();
                titles.put(key, new Title(key, entry.text, entry.rainbow));
            }
        }
        if (format.grants != null) {
            for (Map.Entry<String, GrantEntry> item : format.grants.entrySet()) {
                UUID uuid = parseUuid(item.getKey());
                GrantEntry entry = item.getValue();
                if (uuid == null || entry == null) {
                    continue;
                }
                LinkedHashSet<String> ids = new LinkedHashSet<>();
                if (entry.titles != null) {
                    for (String id : entry.titles) {
                        ids.add(id.toLowerCase());
                    }
                }
                grants.put(uuid, new Grant(entry.name == null ? item.getKey() : entry.name, ids));
            }
        }
    }

    /** 全量写回磁盘（量很小，直接同步写）。 */
    public void save() throws IOException {
        FileFormat format = new FileFormat();
        for (Title title : allTitles()) {
            TitleEntry entry = new TitleEntry();
            entry.text = title.text();
            entry.rainbow = title.rainbow();
            format.titles.put(title.id(), entry);
        }
        for (Map.Entry<UUID, Grant> item : grants.entrySet()) {
            GrantEntry entry = new GrantEntry();
            entry.name = item.getValue().name();
            entry.titles = new ArrayList<>(item.getValue().titles());
            format.grants.put(item.getKey().toString(), entry);
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            GSON.toJson(format, FileFormat.class, writer);
        }
    }

    /** 按小写 id 查称号定义；不存在返回 null。 */
    public Title title(String id) {
        return id == null ? null : titles.get(id.toLowerCase());
    }

    /** 全部称号定义，按 id 排序，供 /cp title list 使用。 */
    public List<Title> allTitles() {
        List<Title> list = new ArrayList<>(titles.values());
        list.sort((a, b) -> a.id().compareTo(b.id()));
        return list;
    }

    public boolean hasGrant(UUID uuid, String id) {
        Grant grant = uuid == null ? null : grants.get(uuid);
        return grant != null && id != null && grant.titles().contains(id.toLowerCase());
    }

    /**
     * 授权一个称号；称号必须已定义。已授权过时返回 false（幂等）。
     */
    public boolean grant(UUID uuid, String name, String id) {
        Title title = title(id);
        if (uuid == null || title == null) {
            return false;
        }
        Grant grant = grants.get(uuid);
        if (grant == null) {
            grant = new Grant(name == null ? uuid.toString() : name, new LinkedHashSet<>());
            grants.put(uuid, grant);
        } else if (name != null && !name.isBlank()) {
            grant = new Grant(name, grant.titles());
            grants.put(uuid, grant);
        }
        return grant.titles().add(title.id());
    }

    /**
     * 收回一个称号。返回是否真的收回了（本来就没有返回 false）。
     * 调用方负责检查该玩家当前是否正使用这个称号并做相应处理。
     */
    public boolean revoke(UUID uuid, String id) {
        Grant grant = uuid == null ? null : grants.get(uuid);
        if (grant == null || id == null) {
            return false;
        }
        return grant.titles().remove(id.toLowerCase());
    }

    /**
     * 玩家被授权、且称号仍有定义的列表（按授权顺序）。
     * 定义已被删除的授权残留在文件里但不显示，重新定义同名称号后自动恢复。
     */
    public List<Title> titlesOf(UUID uuid) {
        Grant grant = uuid == null ? null : grants.get(uuid);
        if (grant == null) {
            return List.of();
        }
        List<Title> result = new ArrayList<>(grant.titles().size());
        for (String id : grant.titles()) {
            Title title = titles.get(id);
            if (title != null) {
                result.add(title);
            }
        }
        return result;
    }

    /** 全部授权记录，按玩家名排序，供 /cp title info 与补全使用。 */
    public List<Map.Entry<UUID, Grant>> allGrants() {
        List<Map.Entry<UUID, Grant>> list = new ArrayList<>(grants.entrySet());
        list.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(
                a.getValue().name() == null ? "" : a.getValue().name(),
                b.getValue().name() == null ? "" : b.getValue().name()));
        return list;
    }

    /** 只取授权记录本身（不带 uuid），按玩家名排序，供补全玩家名列表。 */
    public List<Grant> grantsByName() {
        List<Grant> list = new ArrayList<>();
        for (Map.Entry<UUID, Grant> entry : allGrants()) {
            list.add(entry.getValue());
        }
        return list;
    }

    /** 按玩家名（不区分大小写）查授权记录的 uuid；没有返回 null。 */
    public UUID findGrantUuidByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        for (Map.Entry<UUID, Grant> entry : grants.entrySet()) {
            String granted = entry.getValue().name();
            if (granted != null && granted.equalsIgnoreCase(name)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public int titleCount() {
        return titles.size();
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
