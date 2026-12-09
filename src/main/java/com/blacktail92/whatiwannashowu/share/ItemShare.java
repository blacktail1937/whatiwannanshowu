package com.blacktail92.whatiwannashowu.share;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * 分享一个物品。
 *
 * <p><b>只分享"物品本身"，所以统一按 1 个传递。</b>原因有两个：一是本 mod 的语义就是"给你看这个东西"，
 * 不涉及数量；二是 1.20.1 的物品 NBT 里 {@code Count} 是 byte，大堆叠（精妙背包那种 1000 个）会溢出
 * 成负数，接收端读回来变成空栈 —— 表现是"分享出去谁都没收到"，而且不报错。
 */
public final class ItemShare extends ShareStack {

    private final ItemStack stack;

    public ItemShare(ItemStack stack) {
        var copy = stack.copy();
        if (!copy.isEmpty() && copy.getCount() != 1) {
            copy.setCount(1);
        }
        this.stack = copy;
    }

    /** 已经按 1 个归一化过的副本。 */
    public ItemStack stack() {
        return this.stack;
    }

    @Override
    public ShareType type() {
        return ShareType.ITEM;
    }

    @Override
    public boolean isEmpty() {
        return this.stack.isEmpty();
    }

    @Override
    public Component displayName() {
        return this.stack.getHoverName();
    }

    /**
     * 物品的悬停实际走原版的 {@code HoverEvent.ItemStackInfo}（有原生物品提示），
     * 这个方法只在需要纯文本时用（例如降级显示、或以后做通知类提示）。
     */
    @Override
    public Component hoverText() {
        return this.stack.getHoverName();
    }

    @Override
    public void writeBody(FriendlyByteBuf buf) {
        buf.writeNbt(this.stack.serializeNBT());
    }

    public static ItemShare readBody(FriendlyByteBuf buf) {
        var tag = buf.readNbt();
        return new ItemShare(tag == null ? ItemStack.EMPTY : ItemStack.of(tag));
    }
}
