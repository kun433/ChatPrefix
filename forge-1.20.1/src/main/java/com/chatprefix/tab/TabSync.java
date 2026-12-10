package com.chatprefix.tab;

import java.util.UUID;

import com.chatprefix.ChatPrefix;
import com.chatprefix.chat.ChatSettings;
import com.chatprefix.util.ComponentConverter;

import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * 把前缀同步到 Tab 列表与头顶名牌：用主计分板上的队伍（PlayerTeam prefix）实现。
 *
 * <p>做法与大多数前缀插件一致——为每个「有可显示前缀」的玩家维护一个专属队伍，
 * 前缀段渲染成组件写进 PlayerTeam 的 prefix；没有前缀的玩家从队伍里摘除，
 * 空队伍注销。队伍名固定为 {@code cp + UUID 前 14 个十六进制位}（16 字符，兼容旧客户端）。
 *
 * <p>注意：主计分板队伍是全局唯一的，如果还装了其它同样接管队伍前缀的模组，两边会互相覆盖
 * ——用哪个就关掉另一个（本功能可用 {@code tab.enabled: false} 关闭）。
 * 已在别的模组队伍里的玩家不会被抢走，本同步对它保持沉默。
 */
public final class TabSync {

    private static final String TEAM_PREFIX = "cp";

    private final ChatPrefix plugin;

    public TabSync(ChatPrefix plugin) {
        this.plugin = plugin;
    }

    /** 按当前配置与存储刷新一个玩家的 Tab/头顶前缀；任何时候都可以安全调用。 */
    public void update(ServerPlayer player) {
        if (player == null) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ChatSettings settings = plugin.settings();
        Scoreboard scoreboard = server.getScoreboard();
        String teamName = teamName(player.getUUID());
        PlayerTeam team = scoreboard.getPlayerTeam(teamName);
        ChatPrefix.ResolvedPrefix resolved = plugin.resolvePrefix(
                plugin.store().get(player.getUUID()), plugin.titles());

        MutableComponent prefix;
        if (resolved == null) {
            // 没有前缀：开维度同步时至少显示维度段，否则完全退出队伍
            if (!settings.tabShowDimension()) {
                removeTeam(scoreboard, team, player.getGameProfile().getName());
                return;
            }
            prefix = dimension(player);
            if (isEmpty(prefix)) {
                removeTeam(scoreboard, team, player.getGameProfile().getName());
                return;
            }
        } else {
            prefix = ComponentConverter.convert(
                    plugin.formatter().prefix(resolved.text(), 0, resolved.rainbow()));
            if (settings.tabShowDimension()) {
                MutableComponent dimension = dimension(player);
                if (isEmpty(prefix)) {
                    prefix = dimension;
                } else if (!isEmpty(dimension)) {
                    prefix.append(dimension);
                }
            }
            if (isEmpty(prefix)) {
                removeTeam(scoreboard, team, player.getGameProfile().getName());
                return;
            }
        }
        if (team == null) {
            team = scoreboard.addPlayerTeam(teamName);
        }
        team.setPlayerPrefix(prefix);
        joinTeam(scoreboard, team, player.getGameProfile().getName());
    }
    /** 全部在线玩家重刷；启动与 /cp reload 后调用。 */
    public void refreshAll() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            update(player);
        }
    }

    /** 关闭/重载时清掉本插件注册的所有队伍，不碰别的模组的。 */
    public void cleanup() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        Scoreboard scoreboard = server.getScoreboard();
        for (PlayerTeam team : scoreboard.getPlayerTeams()) {
            if (isOurs(team.getName())) {
                scoreboard.removePlayerTeam(team);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            plugin.enqueueTabUpdate(player.getUUID());
        }
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public void onWorldChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && plugin.settings() != null && plugin.settings().tabShowDimension()) {
            plugin.enqueueTabUpdate(player.getUUID());
        }
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftServer server = player.getServer();
            if (server != null) {
                removePlayer(server.getScoreboard(), player.getUUID(), player.getGameProfile().getName());
            }
        }
    }

    /**
     * 服务器 tick 收尾：逐个处理排队中的 Tab 更新（加入/换维度事件与队内成员变更
     * 都需要等待 scoreboard 完成上一轮广播后再写）。
     */
    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        plugin.flushTabUpdates();
    }

    private MutableComponent dimension(ServerPlayer player) {
        LevelData levelData = player.level().getLevelData();
        String worldName = levelData instanceof net.minecraft.world.level.storage.ServerLevelData serverData
                ? serverData.getLevelName()
                : "";
        return ComponentConverter.convert(plugin.formatter().dimension(
                plugin.environmentKey(player.level().dimension()),
                worldName));
    }

    private static boolean isEmpty(MutableComponent component) {
        if (component == null) {
            return true;
        }
        String text = component.getString();
        return text == null || text.isBlank();
    }

    private void joinTeam(Scoreboard scoreboard, PlayerTeam team, String name) {
        if (team.getPlayers().contains(name)) {
            return;
        }
        PlayerTeam current = scoreboard.getPlayersTeam(name);
        if (current != null && !isOurs(current.getName())) {
            // 别的模组在管这个玩家的队伍，不抢
            return;
        }
        scoreboard.addPlayerToTeam(name, team);
    }

    private void removeTeam(Scoreboard scoreboard, PlayerTeam team, String name) {
        if (team != null && team.getPlayers().contains(name)) {
            scoreboard.removePlayerFromTeam(name, team);
            if (team.getPlayers().isEmpty()) {
                scoreboard.removePlayerTeam(team);
            }
        }
    }

    private void removePlayer(Scoreboard scoreboard, UUID uuid, String name) {
        removeTeam(scoreboard, scoreboard.getPlayerTeam(teamName(uuid)), name);
    }

    private static String teamName(UUID uuid) {
        return TEAM_PREFIX + uuid.toString().replace("-", "").substring(0, 14);
    }

    private static boolean isOurs(String teamName) {
        return teamName.length() == TEAM_PREFIX.length() + 14 && teamName.startsWith(TEAM_PREFIX);
    }
}
