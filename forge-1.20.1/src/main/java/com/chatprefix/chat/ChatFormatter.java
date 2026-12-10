package com.chatprefix.chat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.chatprefix.util.Text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * 纯函数式的聊天行渲染：给定前缀原文、维度、玩家名与消息，产出一整行组件。
 *
 * <p>不读取服务器运行期状态（维度通过参数传入），因此可以脱离服务器做离线断言。
 * 默认模板 {prefix}{dimension}{name}{separator}{message} 对应：
 * {@code [本服][末地]aaa_ovo » 第二个末地城}
 */
public final class ChatFormatter {

    private static final Pattern TOKEN = Pattern.compile("\\{([a-z_]+)\\}");

    private final ChatSettings settings;

    /** 额外的 MiniMessage 标签解析器；null 表示不启用。 */
    private final TagResolver extraTags;

    public ChatFormatter(ChatSettings settings) {
        this(settings, null);
    }

    public ChatFormatter(ChatSettings settings, TagResolver extraTags) {
        this.settings = settings;
        this.extraTags = extraTags;
    }

    public ChatSettings settings() {
        return settings;
    }

    /** 用真实玩家 ID 生成名字组件，并按 name.color 上色（留空则不改动）。 */
    public Component name(String playerId) {
        return Text.tint(Component.text(playerId == null ? "" : playerId), settings.nameColor());
    }

    /**
     * 渲染一整行聊天。
     *
     * @param prefixRaw   op 设置的前缀原文；null 表示没设置，改用配置里的默认（默认空 = 不显示前缀段）
     * @param environment 发送消息时玩家所在维度的键（OVERWORLD/NETHER/THE_END 或 null）
     * @param worldName   世界名，用于自定义维度的标签
     * @param name        名字组件（调用方决定用真实 ID 还是显示名）
     * @param message     玩家消息原文组件，保持原样、不再解析
     * @param rainbowPhase 0-9 的整数相位，只有前缀里的裸 <rainbow> 会受影响；0 表示不动
     * @param rainbow     前缀的彩虹开关（/cp set ... --rainbow）；true 时即使原文里没写
     *                    <rainbow> 也按彩虹渲染
     */
    public Component render(String prefixRaw, String environment, String worldName,
                            Component name, Component message, int rainbowPhase, boolean rainbow) {
        Map<String, Component> parts = new LinkedHashMap<>();
        parts.put("prefix", prefix(prefixRaw, rainbowPhase, rainbow));
        parts.put("dimension", dimension(environment, worldName));
        parts.put("name", name == null ? Component.empty() : name);
        parts.put("separator", separator());
        parts.put("message", message == null ? Component.empty() : message);
        return template(settings.format(), parts);
    }

    public Component prefix(String prefixRaw) {
        return prefix(prefixRaw, 0, false);
    }

    public Component prefix(String prefixRaw, int rainbowPhase) {
        return prefix(prefixRaw, rainbowPhase, false);
    }

    /**
     * 前缀段；未设置或配置为空白时不显示。
     *
     * <p>上色优先级：文字自带的颜色代码 > prefix.color > 方括号跟随相邻文字颜色。
     * 即 {@code /cp set Steve &c大佬} 会得到整段红色的 {@code [大佬]}：文字是红的，
     * 外层方括号跟着变红（前括号取文字首个颜色，后括号取末个颜色）。
     *
     * <p>{@code rainbowPhase} 非 0 时，文字里的裸 {@code <rainbow>} 会被换成带相位的
     * {@code <rainbow:N>}，于是每条消息的彩虹起点不同，看起来像在流动。
     */
    public Component prefix(String prefixRaw, int rainbowPhase, boolean rainbow) {
        String resolved = prefixRaw == null ? settings.prefixDefault() : prefixRaw;
        if (resolved == null || resolved.isBlank()) {
            return Component.empty();
        }
        String raw = rainbow
                ? Text.ensureRainbow(resolved, settings.prefixAllowMiniMessage())
                : resolved;
        Component body = Text.parse(raw, settings.prefixAllowMiniMessage(), rainbowPhase, extraTags);
        String wrapper = settings.prefixWrapper();
        String configured = settings.prefixColor();
        if (wrapper == null || !wrapper.contains("{text}")) {
            // 包裹格式写错时宁可直接显示文字，也不要让 op 设置的前缀凭空消失
            return Text.tint(body, configured);
        }
        if (configured != null && !configured.isBlank()) {
            // prefix.color 已明确指定：整段（含方括号）统一上色，文字自带的颜色仍然优先
            return Text.tint(template(wrapper, Map.of("text", body)), configured);
        }
        int first = wrapper.indexOf("{text}");
        if (first != wrapper.lastIndexOf("{text}")) {
            // wrapper 里写了多个 {text} 属于异常配置，退回「只管文字、不动括号」
            return template(wrapper, Map.of("text", body));
        }
        // 没配 prefix.color：方括号跟随相邻文字的颜色，文字本身没有颜色时保持不变
        int end = first + "{text}".length();
        return Component.empty()
                .append(Text.tint(Text.parse(wrapper.substring(0, first), true, 0, extraTags), Text.firstColor(body)))
                .append(body)
                .append(Text.tint(Text.parse(wrapper.substring(end), true, 0, extraTags), Text.lastColor(body)));
    }

    /** 维度段：主世界 / 下界 / 末地 / 自定义世界名，所有玩家都会有。 */
    public Component dimension(String environmentKey, String worldName) {
        String label = settings.dimensionLabel(environmentKey, worldName);
        if (label == null || label.isBlank()) {
            return Component.empty();
        }
        Component body = Text.parse(label, true, 0, extraTags);
        return Text.tint(template(settings.dimensionWrapper(), Map.of("label", body)),
                settings.dimensionColor(environmentKey));
    }

    /** 名字与消息之间的分隔符。 */
    public Component separator() {
        Component body = Text.parse(settings.separatorText(), true, 0, extraTags);
        return Text.tint(body, settings.separatorColor());
    }

    /**
     * 通用模板替换：{token} 换成对应组件，其余文本按配置解析规则解析（允许 MiniMessage）；
     * 未知占位符原样输出，避免配置里写错一个词就整行消失。
     */
    private Component template(String pattern, Map<String, Component> parts) {
        if (pattern == null || pattern.isEmpty()) {
            return Component.empty();
        }
        Component result = Component.empty();
        Matcher matcher = TOKEN.matcher(pattern);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) {
                result = result.append(Text.parse(pattern.substring(last, matcher.start()), true, 0, extraTags));
            }
            Component replacement = parts.get(matcher.group(1));
            result = result.append(replacement == null ? Component.text(matcher.group()) : replacement);
            last = matcher.end();
        }
        if (last < pattern.length()) {
            result = result.append(Text.parse(pattern.substring(last), true, 0, extraTags));
        }
        return result;
    }
}
