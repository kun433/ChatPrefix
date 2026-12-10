package com.chatprefix;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.chatprefix.chat.ChatFormatter;
import com.chatprefix.chat.ChatSettings;
import com.chatprefix.chat.PrefixStore;
import com.chatprefix.title.TitleStore;
import com.chatprefix.command.PrefixCommand;
import com.chatprefix.tab.TabSync;
import com.chatprefix.util.ComponentConverter;
import com.chatprefix.util.Text;
import com.mojang.brigadier.CommandDispatcher;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.LogicalSidedProvider;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * ChatPrefix（Forge 1.20.1）：在聊天栏里把 op 分配的前缀与玩家所在维度拼到名字前面。
 *
 * <p>默认显示成 {@code [本服][末地]aaa_ovo » 第二个末地城}；
 * 没被设置前缀的玩家不显示前缀段，维度段所有玩家都有。
 *
 * <p>聊天渲染挂在 Forge 的 {@code ServerChatEvent} 上：Forge 在签名消息的
 * unsigned content 里替换装饰结果，1.20.1 的聊天签名照旧有效。
 */
@Mod(ChatPrefix.MODID)
public final class ChatPrefix {

    public static final String MODID = "chatprefix";

    private static ChatPrefix instance;

    /** 聊天事件可能在网络线程读这些字段，指令在主线程替换它们，因此用 volatile。 */
    private volatile PrefixStore store;
    private volatile ChatFormatter formatter;
    private volatile ChatSettings settings;
    private volatile TitleStore titleStore;
    private volatile TabSync tabSync;
    private volatile MinecraftServer server;

    /** 待处理的 Tab 更新队列（事件阶段不直接写计分板，拖到 ServerTick END 统一处理）。 */
    private final ConcurrentLinkedQueue<UUID> pendingTabUpdates = new ConcurrentLinkedQueue<>();

    /** 渲染时实际使用的前缀：文本 + 是否按彩虹渲染。 */
    public record ResolvedPrefix(String text, boolean rainbow) {
    }

    /**
     * 解析「这个玩家此刻应该显示什么前缀」：正在使用的称号优先（定义被删时回落），
     * 否则用手动前缀；两者都没有返回 null（不显示前缀段）。
     */
    public static ResolvedPrefix resolvePrefix(PrefixStore.Entry entry, TitleStore titles) {
        if (entry == null) {
            return null;
        }
        if (entry.title() != null && titles != null) {
            TitleStore.Title title = titles.title(entry.title());
            if (title != null) {
                return new ResolvedPrefix(title.text(), title.rainbow() || entry.rainbow());
            }
        }
        if (entry.prefix() == null || entry.prefix().isBlank()) {
            return null;
        }
        return new ResolvedPrefix(entry.prefix(), entry.rainbow());
    }

    public ChatPrefix() {
        instance = this;
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(this::onCommonSetup);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON,
                ChatPrefixConfigHolder.capture(ChatSettings.buildSpec(new ChatSettings.Holder())),
                MODID + "-common.toml");
        MinecraftForge.EVENT_BUS.register(this);
    }

    public static ChatPrefix instance() {
        return instance;
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        Path configDir = FMLPaths.CONFIGDIR.get().resolve(MODID);
        store = new PrefixStore(configDir.resolve("prefixes.json"));
        titleStore = new TitleStore(configDir.resolve("titles.json"));
        reloadAll();
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        server = event.getServer();
        tabSync = new TabSync(this);
        MinecraftForge.EVENT_BUS.register(tabSync);
        tabSync.refreshAll();

        new PrefixCommand(this).register(event.getServer().getCommands().getDispatcher());

        boolean tab = settings.tabEnabled();
        logger().info("已启用 ChatPrefix " + version()
                + "：前缀 " + store.size() + " 条，称号 " + titleStore.titleCount() + " 个，模板 " + settings.format()
                + "；Tab 同步 " + (tab ? "开" : "关"));
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        PrefixStore current = store;
        if (current != null) {
            try {
                current.save();
            } catch (IOException ex) {
                logger().warn("关闭时写入 prefixes.json 失败：{}", ex.getMessage());
            }
        }
        TabSync sync = tabSync;
        if (sync != null) {
            sync.cleanup();
            MinecraftForge.EVENT_BUS.unregister(sync);
            tabSync = null;
        }
        server = null;
    }

    /** 加入/换维度后延迟到 ServerTick 处理的 Tab 更新。 */
    public void enqueueTabUpdate(UUID playerId) {
        pendingTabUpdates.add(playerId);
    }

    /** TabSync 在每 tick END 调用：处理队列里的更新并按配置做周期兜底。 */
    public void flushTabUpdates() {
        TabSync sync = tabSync;
        if (sync == null) {
            pendingTabUpdates.clear();
            return;
        }
        List<UUID> batch = new ArrayList<>(pendingTabUpdates.size());
        UUID id;
        while ((id = pendingTabUpdates.poll()) != null) {
            batch.add(id);
        }
        MinecraftServer current = server;
        if (current == null) {
            return;
        }
        for (UUID uuid : batch) {
            ServerPlayer player = current.getPlayerList().getPlayer(uuid);
            if (player != null) {
                sync.update(player);
            }
        }
    }

    /** 重读 config 与 prefixes.json / titles.json，供 /cp reload 使用。 */
    public void reloadAll() {
        ChatSettings loaded = ChatSettings.load(com.chatprefix.ChatPrefixConfigHolder.spec());
        this.settings = loaded;
        this.formatter = new ChatFormatter(loaded);
        if (store != null) {
            store.load();
        }
        if (titleStore != null) {
            titleStore.load();
        }
        if (tabSync != null) {
            tabSync.refreshAll();
        }
    }

    public TitleStore titles() {
        return titleStore;
    }

    public TabSync tabSync() {
        return tabSync;
    }

    public PrefixStore store() {
        return store;
    }

    public ChatFormatter formatter() {
        return formatter;
    }

    public ChatSettings settings() {
        return settings;
    }

    public MinecraftServer server() {
        MinecraftServer current = server;
        if (current == null) {
            current = ServerLifecycleHooks.getCurrentServer();
        }
        if (current == null) {
            throw new IllegalStateException("服务器尚未启动");
        }
        return current;
    }

    public org.apache.logging.log4j.Logger logger() {
        return org.apache.logging.log4j.LogManager.getLogger(MODID);
    }

    private String version() {
        return net.minecraftforge.fml.ModList.get().getModContainerById(MODID)
                .map(c -> c.getModInfo().getVersion().toString())
                .orElse("?");
    }

    /** Minecraft 维度 → 配置里的标签键（OVERWORLD/NETHER/THE_END/null）。 */
    public String environmentKey(ResourceKey<Level> dimension) {
        if (dimension == null) {
            return null;
        }
        if (dimension == Level.OVERWORLD) {
            return "OVERWORLD";
        }
        if (dimension == Level.NETHER) {
            return "NETHER";
        }
        if (dimension == Level.END) {
            return "THE_END";
        }
        return null;
    }

    /**
     * 接管聊天行的渲染：把整行替换成「前缀 + 维度 + 名字 + 分隔符 + 消息」。
     *
     * <p>消息本体保持原样（不重解析），1.20.1 的聊天签名挂在消息内容上、
     * Forge 的 hook 修改的是 unsigned decoration，签名校验照旧有效。
     */
    @SubscribeEvent
    public void onChat(net.minecraftforge.event.ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        ChatSettings current = settings;
        ChatFormatter currentFormatter = formatter;
        if (current == null || currentFormatter == null) {
            return;
        }
        String envKey = environmentKey(player.level().dimension());
        LevelData levelData = player.level().getLevelData();
        String worldName = levelData instanceof net.minecraft.world.level.storage.ServerLevelData serverData
                ? serverData.getLevelName()
                : "";
        PrefixStore.Entry entry = store.get(player.getUUID());
        ResolvedPrefix resolved = resolvePrefix(entry, titleStore);
        String prefixRaw = resolved == null ? null : resolved.text();
        boolean prefixRainbow = resolved != null && resolved.rainbow();
        boolean useDisplayName = current.nameUseDisplayName();
        int rainbowPhase = rainbowPhase();

        MutableComponent nameComponent = ComponentConverter.convert(
                currentFormatter.name(useDisplayName
                        ? player.getDisplayName().getString()
                        : player.getGameProfile().getName()));
        // 消息原文：事件里的 message 已经是客户端提交的装饰结果（原版即纯文本），
        // 直接保留原树，不再解析，避免玩家内容被当作标签
        net.minecraft.network.chat.Component messageComponent = event.getMessage();

        MutableComponent line = ComponentConverter.convert(currentFormatter.render(
                prefixRaw, envKey, worldName, ComponentConverter.toAdventure(nameComponent),
                ComponentConverter.toAdventure(messageComponent),
                rainbowPhase, prefixRainbow));
        event.setMessage(line);
    }

    /** 当前时间对应的彩虹相位（1-10）；关掉动画时恒为 0。见 Paper 版同名注释。 */
    private int rainbowPhase() {
        ChatSettings current = settings;
        if (current == null || !current.prefixRainbowAnimate()) {
            return 0;
        }
        double steps = System.currentTimeMillis() / 1000.0 * current.prefixRainbowSpeed();
        return (int) Math.floorMod((long) Math.floor(steps), 10L) + 1;
    }
}
