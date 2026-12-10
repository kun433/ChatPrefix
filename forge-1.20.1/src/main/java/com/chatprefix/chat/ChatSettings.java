package com.chatprefix.chat;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * 从 Forge config（config/chatprefix-client.toml 同目录的 chatprefix.toml）读出的显示设置。
 * 字段在构造时定型，运行期只读。
 */
public final class ChatSettings {

    private final String format;
    private final String prefixDefault;
    private final String prefixWrapper;
    private final String prefixColor;
    private final boolean prefixAllowMiniMessage;
    private final int prefixMaxLength;
    private final boolean prefixRainbowAnimate;
    private final double prefixRainbowSpeed;
    private final String dimensionWrapper;
    private final String dimensionCustomLabel;
    private final Map<String, String> dimensionLabels;
    private final Map<String, String> dimensionColors;
    private final boolean nameUseDisplayName;
    private final String nameColor;
    private final String separatorText;
    private final String separatorColor;
    private final boolean tabEnabled;
    private final boolean tabShowDimension;

    private ChatSettings(String format, String prefixDefault, String prefixWrapper, String prefixColor,
                         boolean prefixAllowMiniMessage, int prefixMaxLength, boolean prefixRainbowAnimate,
                         double prefixRainbowSpeed, String dimensionWrapper, String dimensionCustomLabel,
                         Map<String, String> dimensionLabels, Map<String, String> dimensionColors,
                         boolean nameUseDisplayName, String nameColor, String separatorText,
                         String separatorColor, boolean tabEnabled, boolean tabShowDimension) {
        this.format = format;
        this.prefixDefault = prefixDefault;
        this.prefixWrapper = prefixWrapper;
        this.prefixColor = prefixColor;
        this.prefixAllowMiniMessage = prefixAllowMiniMessage;
        this.prefixMaxLength = prefixMaxLength;
        this.prefixRainbowAnimate = prefixRainbowAnimate;
        this.prefixRainbowSpeed = prefixRainbowSpeed;
        this.dimensionWrapper = dimensionWrapper;
        this.dimensionCustomLabel = dimensionCustomLabel;
        this.dimensionLabels = Map.copyOf(dimensionLabels);
        this.dimensionColors = Map.copyOf(dimensionColors);
        this.nameUseDisplayName = nameUseDisplayName;
        this.nameColor = nameColor;
        this.separatorText = separatorText;
        this.separatorColor = separatorColor;
        this.tabEnabled = tabEnabled;
        this.tabShowDimension = tabShowDimension;
    }

    /** ForgeConfigSpec 里的全部配置项；ChatPrefix 主类在注册 config 时调用。 */
    public static ForgeConfigSpec buildSpec(Holder holder) {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("一整行聊天的模板，按占位符拼接。可用：{prefix} {dimension} {name} {separator} {message}")
                .define("format", "{prefix}{dimension}{name}{separator}{message}");

        builder.push("prefix");
        builder.comment("玩家没有被设置前缀时显示什么；留空表示这一整段不显示")
                .define("default", "");
        builder.comment("前缀外层包裹格式；{text} 是 op 用指令输入的原文字")
                .define("wrapper", "[{text}]");
        builder.comment("前缀默认颜色。留空则外层方括号跟随文字颜色；op 在文字里写的颜色代码始终优先")
                .define("color", "");
        builder.comment("是否允许在前缀里使用 MiniMessage 标签（<red>、<bold>）。false 时 < > 只当普通字符")
                .define("allowMinimessage", true);
        builder.comment("前缀最大长度，按去掉颜色代码后的可见字符数计算；0 表示不限制")
                .defineInRange("maxLength", 24, 0, Integer.MAX_VALUE);
        builder.push("rainbow");
        builder.comment("前缀里写 <rainbow>（不带相位）时，让每条消息的彩虹起点随时间前移（10 格 = 一整圈）")
                .define("animate", true);
        builder.comment("每秒推进多少格相位；10 格 = 一整圈")
                .defineInRange("speed", 1.0, 0.0, 100.0);
        builder.pop();
        builder.pop();

        builder.push("dimension");
        builder.comment("维度标签外层包裹格式；{label} 是 labels 里的文字")
                .define("wrapper", "[{label}]");
        builder.comment("自定义维度（数据包/模组世界）的标签，{world} 是世界名")
                .define("customLabel", "{world}");
        builder.push("labels");
        builder.define("OVERWORLD", "主世界");
        builder.define("NETHER", "下界");
        builder.define("THE_END", "末地");
        builder.pop();
        builder.push("colors");
        builder.define("OVERWORLD", "green");
        builder.define("NETHER", "red");
        builder.define("THE_END", "light_purple");
        builder.define("CUSTOM", "yellow");
        builder.pop();
        builder.pop();

        builder.push("name");
        builder.comment("true = 用服务端的显示名（计分板队伍会改变它）；false = 始终用真实 ID")
                .define("useDisplayName", false);
        builder.comment("名字颜色；留空表示不改动（保留原版颜色或队伍颜色）")
                .define("color", "");
        builder.pop();

        builder.push("separator");
        builder.comment("名字与消息之间的分隔符")
                .define("text", " » ");
        builder.define("color", "gray");
        builder.pop();

        builder.push("tab");
        builder.comment("把前缀同步到 Tab 列表与头顶名牌：用计分板队伍 prefix 实现。"
                + "注意与其它接管队伍前缀的模组互斥。")
                .define("enabled", true);
        builder.comment("Tab/头顶是否也显示维度标签（换维度时自动刷新）")
                .define("showDimension", false);
        builder.pop();

        return builder.build();
    }

    /** 从已加载的 ForgeConfigSpec 值读出设置；ChatSettings 在 reload 时重建。 */
    public static ChatSettings load(ForgeConfigSpec spec) {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("OVERWORLD", specValue(spec, "dimension.labels.OVERWORLD", "主世界"));
        labels.put("NETHER", specValue(spec, "dimension.labels.NETHER", "下界"));
        labels.put("THE_END", specValue(spec, "dimension.labels.THE_END", "末地"));

        Map<String, String> colors = new LinkedHashMap<>();
        colors.put("OVERWORLD", specValue(spec, "dimension.colors.OVERWORLD", "green"));
        colors.put("NETHER", specValue(spec, "dimension.colors.NETHER", "red"));
        colors.put("THE_END", specValue(spec, "dimension.colors.THE_END", "light_purple"));
        colors.put("CUSTOM", specValue(spec, "dimension.colors.CUSTOM", "yellow"));

        return new ChatSettings(
                specValue(spec, "format", "{prefix}{dimension}{name}{separator}{message}"),
                specValue(spec, "prefix.default", ""),
                specValue(spec, "prefix.wrapper", "[{text}]"),
                specValue(spec, "prefix.color", ""),
                specBool(spec, "prefix.allowMinimessage", true),
                specInt(spec, "prefix.maxLength", 24),
                specBool(spec, "prefix.rainbow.animate", true),
                specDouble(spec, "prefix.rainbow.speed", 1.0),
                specValue(spec, "dimension.wrapper", "[{label}]"),
                specValue(spec, "dimension.customLabel", "{world}"),
                labels,
                colors,
                specBool(spec, "name.useDisplayName", false),
                specValue(spec, "name.color", ""),
                specValue(spec, "separator.text", " » "),
                specValue(spec, "separator.color", "gray"),
                specBool(spec, "tab.enabled", true),
                specBool(spec, "tab.showDimension", false));
    }

    private static String specValue(ForgeConfigSpec spec, String path, String fallback) {
        Object value = spec.getValues().get(path);
        return value instanceof String s && !s.isEmpty() ? s : fallback;
    }

    private static boolean specBool(ForgeConfigSpec spec, String path, boolean fallback) {
        Object value = spec.getValues().get(path);
        return value instanceof Boolean b ? b : fallback;
    }

    private static int specInt(ForgeConfigSpec spec, String path, int fallback) {
        Object value = spec.getValues().get(path);
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static double specDouble(ForgeConfigSpec spec, String path, double fallback) {
        Object value = spec.getValues().get(path);
        return value instanceof Number n ? n.doubleValue() : fallback;
    }

    public String format() {
        return format;
    }

    public String prefixDefault() {
        return prefixDefault;
    }

    public String prefixWrapper() {
        return prefixWrapper;
    }

    public String prefixColor() {
        return prefixColor;
    }

    public boolean prefixAllowMiniMessage() {
        return prefixAllowMiniMessage;
    }

    public int prefixMaxLength() {
        return prefixMaxLength;
    }

    public boolean prefixRainbowAnimate() {
        return prefixRainbowAnimate;
    }

    public double prefixRainbowSpeed() {
        return prefixRainbowSpeed;
    }

    public String dimensionWrapper() {
        return dimensionWrapper;
    }

    public boolean nameUseDisplayName() {
        return nameUseDisplayName;
    }

    public String nameColor() {
        return nameColor;
    }

    public String separatorText() {
        return separatorText;
    }

    public String separatorColor() {
        return separatorColor;
    }

    public boolean tabEnabled() {
        return tabEnabled;
    }

    public boolean tabShowDimension() {
        return tabShowDimension;
    }

    /** 维度标签文案；主世界 / 下界 / 末地之外的维度用 custom-label 模板（{world} 为世界名）。 */
    public String dimensionLabel(String environmentKey, String worldName) {
        String label = environmentKey == null ? null : dimensionLabels.get(environmentKey);
        if (label != null) {
            return label;
        }
        return dimensionCustomLabel.replace("{world}", worldName == null ? "" : worldName);
    }

    /** 维度标签颜色；自定义维度取 colors.CUSTOM。 */
    public String dimensionColor(String environmentKey) {
        return dimensionColors.getOrDefault(environmentKey == null ? "CUSTOM" : environmentKey, "");
    }

    /** config 值的临时挂载点，供 buildSpec 向 ChatPrefix 回传。 */
    public static final class Holder {
    }
}
