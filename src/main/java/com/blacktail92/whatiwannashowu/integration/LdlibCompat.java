package com.blacktail92.whatiwannashowu.integration;

import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.lowdragmc.lowdraglib.gui.modular.ModularUIGuiContainer;
import com.mojang.logging.LogUtils;
import dev.emi.emi.api.stack.EmiStack;
import mezz.jei.api.runtime.IClickableIngredient;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.fluids.FluidStack;
import org.slf4j.Logger;

/**
 * ldlib（GT 和各路 ModularUI 界面用的底层库）的取物适配。
 *
 * <p><b>这个类是全仓库唯一引用 ldlib 类型的地方</b>：ldlib 没装时，任何人碰它都会
 * {@code NoClassDefFoundError}，所以调用方必须先判断 {@link Config#IS_LDLIB_LOADED} 再来调
 * {@link #pick} —— 那个开关只读 {@code ModList}，本身不碰 ldlib。
 *
 * <p><b>为什么不借 ldlib 的 {@code ModularUIJeiHandler}</b>：它的实现是
 * <pre>
 * Object o = screen.modularUI.mainGroup.getXEIIngredientOverMouse(x, y);
 * return o instanceof IClickableIngredient ? Optional.of(o) : Optional.empty();
 * </pre>
 * 装了 EMI 的整合包里，ldlib 交给它的是 EMI 的类型（{@code FluidEmiStack}），被那个
 * {@code instanceof} 判掉 → 永远返回空。所以我们自己调 {@code mainGroup} 拿到原始对象，再按类型分支。
 */
public final class LdlibCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private LdlibCompat() {
    }

    /**
     * 问 ldlib："这个 ModularUI 界面里，鼠标下是什么？"（坐标是 GUI 空间原值）
     *
     * @return 没有时返回 {@code null}（调用方继续往下一层兜底）
     */
    public static ShareStack pick(Screen screen, double mouseX, double mouseY) {
        if (!Config.IS_LDLIB_LOADED) return null;
        if (!(screen instanceof ModularUIGuiContainer ui)) return null;

        try {
            var raw = ui.modularUI.mainGroup.getXEIIngredientOverMouse(mouseX, mouseY);
            if (raw == null) return null;

            // ① 没装 EMI（或 ldlib 走了 JEI 分支）：给的是 JEI 的 ClickableIngredient
            if (raw instanceof IClickableIngredient<?> clickable) {
                return toShare(clickable.getIngredient());
            }

            // ② 装了 EMI：给的是 EMI 的 FluidEmiStack / ItemEmiStack
            if (Config.IS_EMI_LOADED && raw instanceof EmiStack emiStack) {
                var item = emiStack.getItemStack();
                if (item != null && !item.isEmpty()) return new ItemShare(item);

                var fluid = emiStack.getKeyOfType(Fluid.class);
                if (fluid != null) {
                    long amount = emiStack.getAmount();
                    int clamped = amount > 0 ? (int) Math.min(Integer.MAX_VALUE, amount) : 1000;
                    return new FluidShare(new FluidStack(fluid, clamped));
                }
            }
        } catch (Throwable t) {
            // 连 LinkageError 一起兜：ldlib/JEI/EMI 版本漂移时只丢这一层，不能炸掉整个分享
            LOGGER.warn("[wiwsu] ldlib pick failed", t);
        }

        return null;
    }

    /** JEI 成分 → 分享对象；物品优先，其次流体，其余类型不认。 */
    private static ShareStack toShare(Object ingredient) {
        if (ingredient instanceof ItemStack stack && !stack.isEmpty()) return new ItemShare(stack);
        if (ingredient instanceof FluidStack fluid && !fluid.isEmpty()) return new FluidShare(fluid);
        return null;
    }
}
