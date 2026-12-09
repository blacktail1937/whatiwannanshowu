package com.blacktail92.whatiwannashowu.share;

import net.minecraft.network.FriendlyByteBuf;

import java.util.Map;
import java.util.function.Function;

/**
 * 组合根（composition root）：<b>全项目唯一允许同时认识抽象与实现的地方</b>。
 *
 * <p>{@link ShareStack} 只依赖 {@link ShareType} 和这个类，不引用任何子类；
 * {@link ShareType} 只管类型 id，也不认识任何类；{@link ItemShare} / {@link FluidShare}
 * 只往上看 {@link ShareStack}。方向是"实现依赖抽象"，所以新增一种分享类型时，
 * 只有这里的映射表需要改（外加一个新的子类），高层不用动。
 *
 * <p>包内可见即可：外部只需要 {@link ShareStack#read(FriendlyByteBuf)} /
 * {@link ShareStack#fromBytes(byte[])}。
 */
final class ShareDecoders {

    private static final Map<ShareType, Function<FriendlyByteBuf, ShareStack>> DECODERS = Map.of(
            ShareType.ITEM, ItemShare::readBody,
            ShareType.FLUID, FluidShare::readBody);

    private ShareDecoders() {
    }

    /**
     * 按类型找对应的解码器读正文。
     *
     * @return 没有对应解码器时返回 {@code null}（调用方按"读不出来"处理）
     */
    static ShareStack read(ShareType type, FriendlyByteBuf buf) {
        var decoder = DECODERS.get(type);
        return decoder == null ? null : decoder.apply(buf);
    }
}
