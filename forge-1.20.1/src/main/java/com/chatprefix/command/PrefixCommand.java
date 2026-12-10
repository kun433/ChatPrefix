package com.chatprefix.command;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.chatprefix.ChatPrefix;
import com.chatprefix.chat.ChatSettings;
import com.chatprefix.chat.PrefixStore;
import com.chatprefix.title.TitleStore;
import com.chatprefix.util.ComponentConverter;
import com.chatprefix.util.Text;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.ChatFormatting;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /chatprefix（别名 /cp）—— op 给玩家设置聊天前缀；玩家可自切称号。
 *
 * <p>挂 brigadier：set / rainbow / remove / get / list / title / use / titles / preview / reload / help。
 */
public final class PrefixCommand {

    private static final String PERMISSION_ADMIN = "chatprefix.admin";
    private static final String PERMISSION_USE = "chatprefix.use";

    private final ChatPrefix plugin;

    public PrefixCommand(ChatPrefix plugin) {
        this.plugin = plugin;
    }

    /** 注册全部子指令；ChatPrefix 主类在 RegisterCommandsEvent 里调用。 */
    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = literal("chatprefix");
        // /cp 与 /chatprefix 两个入口挂同一棵树
        dispatcher.register(root);
        registerChildren(root);
        LiteralArgumentBuilder<CommandSourceStack> alias = literal("cp");
        registerChildren(alias);
        dispatcher.register(alias);
    }

    private void registerChildren(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(literal("set")
                .requires(src -> src.hasPermission(2))
                .then(argument("player", StringArgumentType.word())
                        .then(argument("flags", StringArgumentType.greedyString())
                                .executes(ctx -> set(ctx, true)))
                        .executes(ctx -> usage(ctx.getSource(), "chatprefix set <玩家> [--rainbow] <文字>"))));
        root.then(literal("rainbow")
                .requires(src -> src.hasPermission(2))
                .then(argument("player", StringArgumentType.word())
                        .then(literal("on").executes(ctx -> rainbow(ctx, true)))
                        .then(literal("off").executes(ctx -> rainbow(ctx, false)))));
        root.then(literal("remove")
                .requires(src -> src.hasPermission(2))
                .then(argument("player", StringArgumentType.word())
                        .executes(this::remove)));
        root.then(literal("get")
                .requires(src -> src.hasPermission(2))
                .then(argument("player", StringArgumentType.word())
                        .executes(this::get)));
        root.then(literal("list")
                .requires(src -> src.hasPermission(2))
                .executes(this::list));
        root.then(literal("title")
                .requires(src -> src.hasPermission(2))
                .then(literal("list").executes(this::titleList))
                .then(literal("grant")
                        .then(argument("player", StringArgumentType.word())
                                .then(argument("title", StringArgumentType.word())
                                        .suggests(TITLE_SUGGESTIONS)
                                        .executes(ctx -> titleGrant(ctx, true)))))
                .then(literal("revoke")
                        .then(argument("player", StringArgumentType.word())
                                .then(argument("title", StringArgumentType.word())
                                        .executes(ctx -> titleGrant(ctx, false)))))
                .then(literal("set")
                        .then(argument("player", StringArgumentType.word())
                                .then(argument("title", StringArgumentType.word())
                                        .suggests(TITLE_SUGGESTIONS_WITH_NONE)
                                        .executes(this::titleSet))))
                .then(literal("info")
                        .executes(this::titleInfoAll)
                        .then(argument("player", StringArgumentType.word())
                                .executes(this::titleInfo))));
        root.then(literal("use")
                .requires(src -> src.hasPermission(0))
                .then(argument("title", StringArgumentType.word())
                        .suggests(OWN_TITLE_SUGGESTIONS)
                        .executes(this::use)));
        root.then(literal("titles")
                .requires(src -> src.hasPermission(0))
                .executes(this::titlesSelf));
        root.then(literal("preview")
                .requires(src -> src.hasPermission(2))
                .then(argument("text", StringArgumentType.greedyString())
                        .executes(this::preview)));
        root.then(literal("reload")
                .requires(src -> src.hasPermission(2))
                .executes(this::reload));
        root.then(literal("help").executes(ctx -> help(ctx.getSource())));
        root.executes(ctx -> help(ctx.getSource()));
    }

    /** 玩家名参数：在线玩家 + 存储与授权记录里的离线玩家，一并补全。 */
    private static final SuggestionProvider<CommandSourceStack> TITLE_SUGGESTIONS = (ctx, builder) -> {
        ChatPrefix plugin = ChatPrefix.instance();
        for (TitleStore.Title title : plugin.titles().allTitles()) {
            builder.suggest(title.id());
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> TITLE_SUGGESTIONS_WITH_NONE = (ctx, builder) -> {
        ChatPrefix plugin = ChatPrefix.instance();
        builder.suggest("none");
        for (TitleStore.Title title : plugin.titles().allTitles()) {
            builder.suggest(title.id());
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> OWN_TITLE_SUGGESTIONS = (ctx, builder) -> {
        builder.suggest("none");
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        ChatPrefix plugin = ChatPrefix.instance();
        for (TitleStore.Title title : plugin.titles().titlesOf(player.getUUID())) {
            builder.suggest(title.id());
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> PLAYER_NAME_SUGGESTIONS = (ctx, builder) -> {
        ChatPrefix plugin = ChatPrefix.instance();
        for (ServerPlayer online : ctx.getSource().getServer().getPlayerList().getPlayers()) {
            builder.suggest(online.getGameProfile().getName());
        }
        for (PrefixStore.Entry entry : plugin.store().all()) {
            if (entry.name() != null) {
                builder.suggest(entry.name());
            }
        }
        for (TitleStore.Grant grant : plugin.titles().grantsByName()) {
            if (grant.name() != null) {
                builder.suggest(grant.name());
            }
        }
        return builder.buildFuture();
    };

    // ------------------------------------------------------------------ helpers

    private record Target(UUID uuid, String name) {
    }

    /**
     * 先看在线玩家，再看前缀存储与称号授权记录里的离线玩家名。
     * 不做网络查询：离线且无记录的玩家必须先上线一次。
     */
    private Target resolve(String name) {
        ServerPlayer online = plugin.server().getPlayerList().getPlayerByName(name);
        if (online != null) {
            return new Target(online.getUUID(), online.getGameProfile().getName());
        }
        PrefixStore.Entry entry = plugin.store().findByName(name);
        if (entry != null) {
            return new Target(entry.uuid(), entry.name());
        }
        UUID fromGrant = plugin.titles().findGrantUuidByName(name);
        if (fromGrant != null) {
            return new Target(fromGrant, name);
        }
        return null;
    }

    private void refreshTab(UUID uuid) {
        if (uuid == null) {
            return;
        }
        ServerPlayer online = plugin.server().getPlayerList().getPlayer(uuid);
        if (online != null) {
            plugin.tabSync().update(online);
        }
    }

    private boolean save(CommandSourceStack source) {
        try {
            plugin.store().save();
            return true;
        } catch (IOException ex) {
            plugin.logger().warn("写入 prefixes.json 失败：{}", ex.getMessage());
            reply(source, error("内存里已生效，但写入 prefixes.json 失败：" + ex.getMessage()));
            return false;
        }
    }

    private static MutableComponent text(String value, ChatFormatting color) {
        return Component.literal(value).withStyle(color);
    }

    private static MutableComponent error(String value) {
        return text(value, ChatFormatting.RED);
    }

    private static MutableComponent fine(String value) {
        return text(value, ChatFormatting.GRAY);
    }

    private static void reply(CommandSourceStack source, MutableComponent message) {
        source.sendSuccess(() -> text("[聊天前缀] ", ChatFormatting.GOLD).append(message), false);
    }

    /** adventure 预览组件 → 原版组件。 */
    private MutableComponent previewOf(net.kyori.adventure.text.Component component) {
        return ComponentConverter.convert(component);
    }

    private static boolean isRainbowFlag(String token) {
        if (token == null) {
            return false;
        }
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "--rainbow", "-r", "rainbow", "彩虹" -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ sub commands

    private int usage(CommandSourceStack source, String usage) {
        reply(source, error("用法：" + usage));
        return 1;
    }

    private int set(CommandContext<CommandSourceStack> ctx, boolean hasFlags) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        Target target = resolve(name);
        if (target == null) {
            reply(source, error("找不到玩家 " + name + "：他不在线，服务器也没有他的记录。让他先上线一次再设置。"));
            return 0;
        }
        List<String> tokens = new ArrayList<>();
        if (hasFlags) {
            String raw = StringArgumentType.getString(ctx, "flags");
            for (String token : raw.split(" ")) {
                if (!token.isBlank()) {
                    tokens.add(token);
                }
            }
        }
        if (tokens.isEmpty()) {
            return usage(source, "chatprefix set <玩家> [--rainbow] <文字>");
        }
        if (tokens.size() == 1 && isRainbowFlag(tokens.get(0))) {
            reply(source, error("开关后面还需要前缀文字：/cp set <玩家> --rainbow <文字>"));
            return 0;
        }
        boolean rainbow = false;
        while (tokens.size() > 1 && isRainbowFlag(tokens.get(0))) {
            rainbow = true;
            tokens.remove(0);
        }
        while (tokens.size() > 1 && isRainbowFlag(tokens.get(tokens.size() - 1))) {
            rainbow = true;
            tokens.remove(tokens.size() - 1);
        }
        String text = String.join(" ", tokens).trim();
        int visible = Text.visibleLength(text);
        int max = plugin.settings().prefixMaxLength();
        if (visible == 0) {
            reply(source, error("前缀不能是空白。要取消前缀请用 /cp remove " + target.name()));
            return 0;
        }
        if (max > 0 && visible > max) {
            reply(source, error("前缀太长了：可见长度 " + visible + " 个字符，上限 " + max
                    + "（可改 config 的 prefix.maxLength，填 0 表示不限制）。"));
            return 0;
        }
        plugin.store().set(target.uuid(), target.name(), text, rainbow);
        if (!save(source)) {
            return 0;
        }
        refreshTab(target.uuid());
        MutableComponent reply = fine("已把 ")
                .append(text(target.name(), ChatFormatting.WHITE))
                .append(fine(" 的前缀设为 "))
                .append(previewOf(plugin.formatter().prefix(text, 1, rainbow)))
                .append(text("（原文：" + text + "，彩虹：" + (rainbow ? "开" : "关") + "）", ChatFormatting.DARK_GRAY));
        reply(source, reply);
        return 1;
    }

    private int rainbow(CommandContext<CommandSourceStack> ctx, boolean on) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        Target target = resolve(name);
        PrefixStore.Entry entry = target != null
                ? plugin.store().get(target.uuid())
                : plugin.store().findByName(name);
        if (entry == null) {
            reply(source, error(name + " 还没有设置前缀，先 /cp set 再开彩虹。"));
            return 0;
        }
        plugin.store().set(entry.uuid(), entry.name(), entry.prefix(), on);
        if (!save(source)) {
            return 0;
        }
        reply(source, fine("已把 ")
                .append(text(entry.name(), ChatFormatting.WHITE))
                .append(fine(" 的前缀彩虹设为 " + (on ? "开" : "关") + "："))
                .append(previewOf(plugin.formatter().prefix(entry.prefix(), 1, on))));
        refreshTab(entry.uuid());
        return 1;
    }

    private int remove(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        Target target = resolve(name);
        PrefixStore.Entry removed;
        if (target != null) {
            removed = plugin.store().remove(target.uuid());
        } else {
            PrefixStore.Entry found = plugin.store().findByName(name);
            removed = found == null ? null : plugin.store().remove(found.uuid());
        }
        if (removed == null) {
            reply(source, error(name + " 本来就没有设置前缀。"));
            return 0;
        }
        if (!save(source)) {
            return 0;
        }
        reply(source, fine("已删除 ")
                .append(text(removed.name(), ChatFormatting.WHITE))
                .append(fine(" 的前缀（原为 "))
                .append(previewOf(plugin.formatter().prefix(removed.prefix())))
                .append(fine("），聊天里不再显示前缀段。")));
        refreshTab(removed.uuid());
        return 1;
    }

    private int get(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        Target target = resolve(name);
        PrefixStore.Entry entry = target != null
                ? plugin.store().get(target.uuid())
                : plugin.store().findByName(name);
        if (entry == null) {
            reply(source, error(name + " 没有设置前缀，聊天里不显示前缀段。"));
            return 0;
        }
        ChatPrefix.ResolvedPrefix resolved = ChatPrefix.resolvePrefix(entry, plugin.titles());
        MutableComponent shown = resolved == null ? Component.empty()
                : previewOf(plugin.formatter().prefix(resolved.text(), 1, resolved.rainbow()));
        String note = entry.title() != null ? "；正在使用称号 " + entry.title() : "";
        reply(source, fine(entry.name() + " 的前缀是 ")
                .append(shown)
                .append(text("（原文：" + entry.prefix() + "；彩虹："
                        + (resolved != null && resolved.rainbow() ? "开" : "关") + note + "）",
                        ChatFormatting.DARK_GRAY)));
        return 1;
    }

    private int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<PrefixStore.Entry> all = plugin.store().all();
        if (all.isEmpty()) {
            reply(source, error("目前没有任何玩家设置前缀。"));
            return 0;
        }
        reply(source, fine("共 " + all.size() + " 条前缀："));
        int shown = 0;
        for (PrefixStore.Entry entry : all) {
            if (shown++ >= 100) {
                reply(source, text("…还有 " + (all.size() - 100) + " 条未显示。", ChatFormatting.DARK_GRAY));
                break;
            }
            MutableComponent preview = shownOf(entry);
            source.sendSuccess(() -> text(" - ", ChatFormatting.DARK_GRAY)
                    .append(text(entry.name(), ChatFormatting.WHITE))
                    .append(Component.literal(" "))
                    .append(preview)
                    .append(text("  原文：" + entry.prefix()
                            + (entry.title() != null ? "（称号 " + entry.title() + "）" : ""),
                            ChatFormatting.DARK_GRAY)), false);
        }
        return 1;
    }

    /** 按实际生效规则（称号优先）渲染一条前缀的预览，供指令回显。 */
    private MutableComponent shownOf(PrefixStore.Entry entry) {
        ChatPrefix.ResolvedPrefix resolved = ChatPrefix.resolvePrefix(entry, plugin.titles());
        return resolved == null ? Component.empty()
                : previewOf(plugin.formatter().prefix(resolved.text(), 1, resolved.rainbow()));
    }

    private int titleList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<TitleStore.Title> titles = plugin.titles().allTitles();
        if (titles.isEmpty()) {
            reply(source, error("称号池是空的：在 config/chatprefix/titles.json 里定义（改完 /cp reload）。"));
            return 0;
        }
        reply(source, fine("共 " + titles.size() + " 个称号："));
        for (TitleStore.Title title : titles) {
            source.sendSuccess(() -> text(" - ", ChatFormatting.DARK_GRAY)
                    .append(text(title.id(), ChatFormatting.WHITE))
                    .append(text("  ", ChatFormatting.DARK_GRAY))
                    .append(previewOf(plugin.formatter().prefix(title.text(), 1, title.rainbow())))
                    .append(text(title.rainbow() ? "  （彩虹）" : "", ChatFormatting.DARK_GRAY)), false);
        }
        return 1;
    }

    private int titleGrant(CommandContext<CommandSourceStack> ctx, boolean grant) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        String id = StringArgumentType.getString(ctx, "title");
        Target target = resolve(name);
        if (target == null) {
            reply(source, error("找不到玩家 " + name + "。"));
            return 0;
        }
        if (grant) {
            if (plugin.titles().grant(target.uuid(), target.name(), id)) {
                if (!save(source)) {
                    return 0;
                }
                TitleStore.Title title = plugin.titles().title(id);
                if (title != null) {
                    reply(source, fine("已把称号 ")
                            .append(previewOf(plugin.formatter().prefix(title.text(), 1, title.rainbow())))
                            .append(fine(" 授权给 " + target.name()
                                    + "。他自己用 /cp use " + title.id() + " 就能戴上。")));
                }
            } else {
                reply(source, error("没有这个称号（先在 titles.json 里定义）或 " + target.name() + " 已经有它的授权了。"));
            }
            return 1;
        }
        String lower = id.toLowerCase(Locale.ROOT);
        if (!plugin.titles().revoke(target.uuid(), lower)) {
            reply(source, error(target.name() + " 本来就没有这个称号的授权。"));
            return 0;
        }
        PrefixStore.Entry entry = plugin.store().get(target.uuid());
        if (entry != null && lower.equalsIgnoreCase(entry.title())) {
            // 正在戴的称号被收回：摘下来，回到手动前缀
            plugin.store().setTitle(target.uuid(), target.name(), null);
        }
        if (!save(source)) {
            return 0;
        }
        refreshTab(target.uuid());
        reply(source, fine("已收回 " + target.name() + " 的称号 " + lower + "。"));
        return 1;
    }

    private int titleSet(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        String id = StringArgumentType.getString(ctx, "title");
        Target target = resolve(name);
        if (target == null) {
            reply(source, error("找不到玩家 " + name + "。"));
            return 0;
        }
        TitleStore.Title title = id.equalsIgnoreCase("none") ? null : plugin.titles().title(id);
        if (id.equalsIgnoreCase("none")) {
            plugin.store().setTitle(target.uuid(), target.name(), null);
        } else {
            if (title == null) {
                reply(source, error("没有这个称号：先在 titles.json 里定义（改完 /cp reload）。"));
                return 0;
            }
            plugin.store().setTitle(target.uuid(), target.name(), title.id());
        }
        if (!save(source)) {
            return 0;
        }
        refreshTab(target.uuid());
        PrefixStore.Entry updated = plugin.store().get(target.uuid());
        reply(source, fine("已把 ")
                .append(text(target.name(), ChatFormatting.WHITE))
                .append(fine(id.equalsIgnoreCase("none") ? " 的称号摘下（回到手动前缀）" : " 的当前称号设为："))
                .append(updated == null ? Component.empty() : shownOf(updated)));
        return 1;
    }

    private int titleInfoAll(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<Map.Entry<UUID, TitleStore.Grant>> grants = plugin.titles().allGrants();
        if (grants.isEmpty()) {
            reply(source, error("还没有任何人被授权称号。"));
            return 0;
        }
        reply(source, fine("共 " + grants.size() + " 个玩家有称号授权："));
        for (Map.Entry<UUID, TitleStore.Grant> record : grants) {
            PrefixStore.Entry entry = plugin.store().get(record.getKey());
            String current = entry == null ? null : entry.title();
            source.sendSuccess(() -> text(" - ", ChatFormatting.DARK_GRAY)
                    .append(text(record.getValue().name(), ChatFormatting.WHITE))
                    .append(fine("：" + record.getValue().titles()
                            + (current == null ? "" : "（当前：" + current + "）"))), false);
        }
        return 1;
    }

    private int titleInfo(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        Target target = resolve(name);
        if (target == null) {
            reply(source, error("找不到玩家 " + name + "。"));
            return 0;
        }
        List<TitleStore.Title> owned = plugin.titles().titlesOf(target.uuid());
        PrefixStore.Entry entry = plugin.store().get(target.uuid());
        String current = entry == null ? null : entry.title();
        StringBuilder ownedText = new StringBuilder();
        for (TitleStore.Title title : owned) {
            if (ownedText.length() > 0) {
                ownedText.append(", ");
            }
            ownedText.append(title.id());
            if (title.id().equalsIgnoreCase(current)) {
                ownedText.append("（当前）");
            }
        }
        if (owned.isEmpty()) {
            ownedText.append("（无授权）");
        }
        reply(source, fine(target.name() + " 的称号：" + ownedText
                + "；手动前缀：" + (entry == null || entry.prefix().isBlank() ? "（无）" : entry.prefix())));
        return 1;
    }

    private int use(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        String id = StringArgumentType.getString(ctx, "title");
        UUID uuid = player.getUUID();
        if (id.equalsIgnoreCase("none") || id.equals("无")) {
            plugin.store().setTitle(uuid, player.getGameProfile().getName(), null);
            if (!save(source)) {
                return 0;
            }
            refreshTab(uuid);
            PrefixStore.Entry entry = plugin.store().get(uuid);
            reply(source, fine("已摘下称号，回到手动前缀：")
                    .append(entry != null && !entry.prefix().isBlank()
                            ? shownOf(entry)
                            : fine("（你没有手动前缀，现在不显示前缀段）")));
            return 1;
        }
        TitleStore.Title title = plugin.titles().title(id);
        if (title == null) {
            reply(source, error("没有这个称号。用 /cp titles 看看你有哪些。"));
            return 0;
        }
        if (!plugin.titles().hasGrant(uuid, title.id())) {
            reply(source, error("你还没有被授权这个称号，找管理要吧。"));
            return 0;
        }
        plugin.store().setTitle(uuid, player.getGameProfile().getName(), title.id());
        if (!save(source)) {
            return 0;
        }
        refreshTab(uuid);
        reply(source, fine("已戴上称号 ")
                .append(previewOf(plugin.formatter().prefix(title.text(), 1, title.rainbow())))
                .append(fine("。用 /cp use none 可随时摘下。")));
        return 1;
    }

    private int titlesSelf(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        List<TitleStore.Title> owned = plugin.titles().titlesOf(player.getUUID());
        PrefixStore.Entry entry = plugin.store().get(player.getUUID());
        String current = entry == null ? null : entry.title();
        if (owned.isEmpty()) {
            reply(source, error("你还没有被授权任何称号。"));
            return 0;
        }
        reply(source, fine("你的称号（用 /cp use <id> 戴上，none 摘下）："));
        for (TitleStore.Title title : owned) {
            boolean wearing = title.id().equalsIgnoreCase(current);
            source.sendSuccess(() -> text(" - ", ChatFormatting.DARK_GRAY)
                    .append(text(title.id(), wearing ? ChatFormatting.YELLOW : ChatFormatting.WHITE))
                    .append(text("  ", ChatFormatting.DARK_GRAY))
                    .append(previewOf(plugin.formatter().prefix(title.text(), 1, title.rainbow())))
                    .append(text(wearing ? "  ← 正在戴" : "", ChatFormatting.GOLD)), false);
        }
        return 1;
    }

    private int preview(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<String> tokens = new ArrayList<>();
        for (String token : StringArgumentType.getString(ctx, "text").split(" ")) {
            if (!token.isBlank()) {
                tokens.add(token);
            }
        }
        boolean rainbow = false;
        while (!tokens.isEmpty() && isRainbowFlag(tokens.get(tokens.size() - 1))) {
            rainbow = true;
            tokens.remove(tokens.size() - 1);
        }
        String text = String.join(" ", tokens).trim();
        if (text.isEmpty()) {
            return usage(source, "chatprefix preview <文字> [--rainbow]");
        }
        reply(source, fine("渲染效果：")
                .append(previewOf(plugin.formatter().prefix(text, 1, rainbow)))
                .append(text("（原文：" + text + "）", ChatFormatting.DARK_GRAY)));
        return 1;
    }

    private int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        plugin.reloadAll();
        reply(source, text("已重载配置、prefixes.json 与 titles.json，当前 " + plugin.store().size() + " 条前缀。",
                ChatFormatting.GREEN));
        return 1;
    }

    private int help(CommandSourceStack source) {
        reply(source, fine("称号用法（所有玩家可用）："));
        source.sendSuccess(() -> text(" /cp titles ", ChatFormatting.YELLOW)
                .append(fine("—— 看看你被授权了哪些称号")), false);
        source.sendSuccess(() -> text(" /cp use <称号|none> ", ChatFormatting.YELLOW)
                .append(fine("—— 戴上 / 摘下称号；手动前缀不受影响")), false);
        reply(source, fine("管理用法（需要权限等级 2 / op）："));
        source.sendSuccess(() -> text(" /cp set <玩家> [--rainbow] <文字> ", ChatFormatting.YELLOW)
                .append(fine("—— 设置前缀；加 --rainbow 前缀就是一直变色的彩虹")), false);
        source.sendSuccess(() -> text(" /cp rainbow <玩家> on|off ", ChatFormatting.YELLOW)
                .append(fine("—— 只开关某位玩家前缀的彩虹")), false);
        source.sendSuccess(() -> text(" /cp remove <玩家> ", ChatFormatting.YELLOW)
                .append(fine("—— 取消前缀")), false);
        source.sendSuccess(() -> text(" /cp get <玩家> ", ChatFormatting.YELLOW)
                .append(fine("—— 查看某位玩家当前的前缀与称号")), false);
        source.sendSuccess(() -> text(" /cp list ", ChatFormatting.YELLOW)
                .append(fine("—— 列出所有已设置的前缀")), false);
        source.sendSuccess(() -> text(" /cp title list|grant|revoke|set|info ", ChatFormatting.YELLOW)
                .append(fine("—— 称号池管理（titles.json）")), false);
        source.sendSuccess(() -> text(" /cp preview <文字> [--rainbow] ", ChatFormatting.YELLOW)
                .append(fine("—— 预览一段前缀文字的渲染效果，不落库")), false);
        source.sendSuccess(() -> text(" /cp reload ", ChatFormatting.YELLOW)
                .append(fine("—— 重载配置、prefixes.json 与 titles.json")), false);
        return 1;
    }
}
