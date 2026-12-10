package com.chatprefix;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * ForgeConfigSpec 的静态持有者：Forge 的 config 注册与读取分属两个生命周期阶段，
 * ChatSettings.load 需要在任意时刻拿到 spec 实例，因此单独存放。
 */
public final class ChatPrefixConfigHolder {

    private static ForgeConfigSpec spec;

    /** 注册时保存 spec 实例，供 ChatSettings.load 任意时刻读取。 */
    static ForgeConfigSpec capture(ForgeConfigSpec value) {
        spec = value;
        return value;
    }

    public static ForgeConfigSpec spec() {
        if (spec == null) {
            throw new IllegalStateException("ChatPrefix 配置尚未注册");
        }
        return spec;
    }

    private ChatPrefixConfigHolder() {
    }
}
