package com.chatprefix.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.LiteralContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * kyori adventure Component（shade 进 jar 的 4.x）↔ 原版 Minecraft Component 双向转换。
 *
 * <p>用「构建树」而不是序列化：不经过 Component.Serializer，避免动态注册表的
 * RegistryOps 线程安全问题；每条聊天消息转换一次，量级很小。
 */
public final class ComponentConverter {

    private ComponentConverter() {
    }

    /** adventure → 原版；null 返回原版空组件。 */
    public static MutableComponent convert(Component component) {
        if (component == null) {
            return net.minecraft.network.chat.Component.empty();
        }
        return convertNode(component);
    }

    private static MutableComponent convertNode(Component node) {
        MutableComponent result;
        if (node instanceof TextComponent text) {
            result = net.minecraft.network.chat.Component.literal(text.content());
        } else if (node instanceof net.kyori.adventure.text.TranslatableComponent translatable) {
            List<net.minecraft.network.chat.Component> args = new ArrayList<>();
            for (Component arg : translatable.args()) {
                args.add(convertNode(arg));
            }
            result = net.minecraft.network.chat.Component.translatable(translatable.key(),
                    args.toArray(new net.minecraft.network.chat.Component[0]));
        } else if (node instanceof net.kyori.adventure.text.KeybindComponent keybind) {
            result = net.minecraft.network.chat.Component.keybind(keybind.keybind());
        } else {
            // 空组件 / 未知类型：当作空文本节点承载样式
            result = net.minecraft.network.chat.Component.empty();
        }

        result = applyStyle(result, node);

        List<Component> children = node.children();
        if (children != null && !children.isEmpty()) {
            for (Component child : children) {
                result = result.append(convertNode(child));
            }
        }
        return result;
    }

    private static MutableComponent applyStyle(MutableComponent component, Component node) {
        net.kyori.adventure.text.format.Style aw = node.style();
        if (aw == null || aw.isEmpty()) {
            return component;
        }
        Style style = Style.EMPTY;
        TextColor color = aw.color();
        if (color != null) {
            style = style.withColor(mcColor(color));
        }
        style = withDecoration(style, aw, TextDecoration.BOLD);
        style = withDecoration(style, aw, TextDecoration.ITALIC);
        style = withDecoration(style, aw, TextDecoration.UNDERLINED);
        style = withDecoration(style, aw, TextDecoration.STRIKETHROUGH);
        style = withDecoration(style, aw, TextDecoration.OBFUSCATED);
        Key font = aw.font();
        if (font != null) {
            style = style.withFont(new net.minecraft.resources.ResourceLocation(font.namespace(), font.value()));
        }
        return component.setStyle(style);
    }

    /**
     * adventure 的装饰状态应用到 MC Style。
     * 1.20.1 的 Style 只有 applyFormat（显式开）；显式关（FALSE）无法表达，
     * 忽略 FALSE——聊天行里父级样式极少，行为与原版一致。
     */
    private static Style withDecoration(Style style, net.kyori.adventure.text.format.Style aw,
                                        TextDecoration decoration) {
        if (aw.decoration(decoration) == TextDecoration.State.TRUE) {
            return style.applyFormat(decorationToMc(decoration));
        }
        return style;
    }

    private static ChatFormatting decorationToMc(TextDecoration decoration) {
        return switch (decoration) {
            case BOLD -> ChatFormatting.BOLD;
            case ITALIC -> ChatFormatting.ITALIC;
            case UNDERLINED -> ChatFormatting.UNDERLINE;
            case STRIKETHROUGH -> ChatFormatting.STRIKETHROUGH;
            case OBFUSCATED -> ChatFormatting.OBFUSCATED;
        };
    }

    private static net.minecraft.network.chat.TextColor mcColor(TextColor color) {
        if (color instanceof net.kyori.adventure.text.format.NamedTextColor named) {
            ChatFormatting formatting = namedToFormatting(named);
            if (formatting != null && formatting.getColor() != null) {
                // 命名颜色直接走 ChatFormatting，保留客户端的降级行为
                return net.minecraft.network.chat.TextColor.fromLegacyFormat(formatting);
            }
        }
        return net.minecraft.network.chat.TextColor.parseColor(color.asHexString());
    }

    private static ChatFormatting namedToFormatting(net.kyori.adventure.text.format.NamedTextColor named) {
        return switch (named.toString()) {
            case "black" -> ChatFormatting.BLACK;
            case "dark_blue" -> ChatFormatting.DARK_BLUE;
            case "dark_green" -> ChatFormatting.DARK_GREEN;
            case "dark_aqua" -> ChatFormatting.DARK_AQUA;
            case "dark_red" -> ChatFormatting.DARK_RED;
            case "dark_purple" -> ChatFormatting.DARK_PURPLE;
            case "gold" -> ChatFormatting.GOLD;
            case "gray" -> ChatFormatting.GRAY;
            case "dark_gray" -> ChatFormatting.DARK_GRAY;
            case "blue" -> ChatFormatting.BLUE;
            case "green" -> ChatFormatting.GREEN;
            case "aqua" -> ChatFormatting.AQUA;
            case "red" -> ChatFormatting.RED;
            case "light_purple" -> ChatFormatting.LIGHT_PURPLE;
            case "yellow" -> ChatFormatting.YELLOW;
            case "white" -> ChatFormatting.WHITE;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ MC → adventure

    /**
     * 原版 → adventure。用于把 ServerChatEvent 里已有的消息树接入
     * ChatFormatter 的渲染管道。
     */
    public static Component toAdventure(net.minecraft.network.chat.Component component) {
        if (component == null) {
            return Component.empty();
        }
        Component result;
        ComponentContents contents = component.getContents();
        if (contents instanceof LiteralContents literal) {
            result = Component.text(literal.text());
        } else if (contents instanceof TranslatableContents translatable) {
            List<Component> args = new ArrayList<>();
            for (Object arg : translatable.getArgs()) {
                if (arg instanceof net.minecraft.network.chat.Component mcArg) {
                    args.add(toAdventure(mcArg));
                } else {
                    args.add(Component.text(String.valueOf(arg)));
                }
            }
            result = Component.translatable(translatable.getKey(), args.toArray(new Component[0]));
        } else if (contents instanceof KeybindContents keybind) {
            result = Component.keybind(keybind.getName());
        } else {
            // 未知内容类型（选择器/计分板等，聊天行里不会出现）：按渲染文本处理
            result = Component.text(component.getString());
        }

        result = result.style(toAdventureStyle(component.getStyle()));

        for (net.minecraft.network.chat.Component sibling : component.getSiblings()) {
            result = result.append(toAdventure(sibling));
        }
        return result;
    }

    private static net.kyori.adventure.text.format.Style toAdventureStyle(Style style) {
        if (style == null || style.isEmpty()) {
            return net.kyori.adventure.text.format.Style.empty();
        }
        net.kyori.adventure.text.format.Style.Builder builder =
                net.kyori.adventure.text.format.Style.style();
        net.minecraft.network.chat.TextColor color = style.getColor();
        if (color != null) {
            TextColor aw = toAdventureColor(color);
            if (aw != null) {
                builder.color(aw);
            }
        }
        if (style.isBold()) {
            builder.decorate(TextDecoration.BOLD);
        }
        if (style.isItalic()) {
            builder.decorate(TextDecoration.ITALIC);
        }
        if (style.isUnderlined()) {
            builder.decorate(TextDecoration.UNDERLINED);
        }
        if (style.isStrikethrough()) {
            builder.decorate(TextDecoration.STRIKETHROUGH);
        }
        if (style.isObfuscated()) {
            builder.decorate(TextDecoration.OBFUSCATED);
        }
        net.minecraft.resources.ResourceLocation font = style.getFont();
        if (font != null && !font.equals(Style.DEFAULT_FONT)) {
            builder.font(Key.key(font.getNamespace(), font.getPath()));
        }
        return builder.build();
    }

    private static TextColor toAdventureColor(net.minecraft.network.chat.TextColor color) {
        String serialized = color.serialize();
        if (!serialized.startsWith("#")) {
            TextColor named = net.kyori.adventure.text.format.NamedTextColor.NAMES.value(
                    serialized.toLowerCase(Locale.ROOT));
            if (named != null) {
                return named;
            }
        }
        try {
            return TextColor.fromHexString(serialized.startsWith("#") ? serialized : "#" + serialized);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
