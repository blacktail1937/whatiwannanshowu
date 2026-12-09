package com.blacktail92.whatiwannashowu.share;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fluids.FluidStack;

/**
 * 分享一种流体（JEI 里那些不是"桶"的液体就是它）。
 *
 * <p>流体没有物品形态，所以：
 * <ul>
 *   <li><b>图标</b>不能走 {@code GuiGraphics#renderItem}（原版根本没有"把流体画进 GUI"的公开方法，
 *       JEI 自己也是手写了一个 {@code FluidTankRenderer}）。但 JEI 通过
 *       {@code IIngredientManager#getIngredientRenderer} 把渲染器公开了，客户端那边直接借它的就行，
 *       不用自己画 quad</li>
 *   <li><b>悬停</b>没有原生的流体类型（聊天组件只有 text/item/entity），只能拼 {@code SHOW_TEXT}；
 *       内容可以借 JEI 的 {@code IIngredientRenderer#getTooltip}，它自带数量之类的信息</li>
 * </ul>
 */
public final class FluidShare extends ShareStack {

    private final FluidStack fluid;

    public FluidShare(FluidStack fluid) {
        this.fluid = fluid.copy();
        // 我们只分享"是哪种流体"，不分享数量；而图标渲染（JEI 的 FluidTankRenderer）是**按 amount
        // 画填充高度**的，AE 这类来源给的 amount 常常是 0/1，画出来几乎看不见（表现成"没有图标"）。
        // 所以这里统一补到 1000：一处修所有来源。
        if (this.fluid.getAmount() <= 0) {
            this.fluid.setAmount(1000);
        }
    }

    /** 已经复制过的流体（含 amount，但目前链接里不显示数量）。 */
    public FluidStack fluid() {
        return this.fluid;
    }

    @Override
    public ShareType type() {
        return ShareType.FLUID;
    }

    @Override
    public boolean isEmpty() {
        return this.fluid.isEmpty();
    }

    /**
     * 只显示流体名，和物品那边"不显示数量"保持一致。
     *
     * <p>以后想显示数量的话，在这里拼成 {@code 水 ×1000 mB} 即可（{@link FluidStack#getAmount()} 自带，
     * 不需要额外传字段）。
     */
    @Override
    public Component displayName() {
        return this.fluid.getDisplayName();
    }

    @Override
    public Component hoverText() {
        return this.fluid.getDisplayName();
    }

    @Override
    public void writeBody(FriendlyByteBuf buf) {
        buf.writeNbt(this.fluid.writeToNBT(new CompoundTag()));
    }

    public static FluidShare readBody(FriendlyByteBuf buf) {
        var tag = buf.readNbt();
        return new FluidShare(tag == null ? FluidStack.EMPTY : FluidStack.loadFluidStackFromNBT(tag));
    }
}
