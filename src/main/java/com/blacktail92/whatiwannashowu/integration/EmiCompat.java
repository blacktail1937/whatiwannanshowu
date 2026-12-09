package com.blacktail92.whatiwannashowu.integration;

import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.logging.LogUtils;
import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.stack.FluidEmiStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.fluids.FluidStack;
import org.slf4j.Logger;

/**
 * EMI 的取物适配。
 *
 * <p>为什么值得单独一层：EMI 有一个**通用**的"鼠标下是什么"入口
 * （{@link EmiApi#getHoveredStack(int, int, boolean)}），而 AE2 / ldlib(GT) 都向 EMI 注册了
 * 自己的集成 —— 所以这一层能同时覆盖"AE 终端里的流体"和"GT 机器里的流体"，
 * 而且不依赖任何单个 mod 的内部实现。
 *
 * <p>只在 {@link Config#IS_EMI_LOADED} 为真时被调用：这个类引用了 EMI 的类型，
 * EMI 缺席时不能被加载。
 */
public final class EmiCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private EmiCompat() {
    }

    /**
     * 问 EMI："这个屏幕上，鼠标下是什么？"（坐标是 GUI 空间，和 JEI 那层同一套）
     *
     * @return 没有时返回 {@code null}（调用方继续往下一层兜底）
     */
    public static ShareStack pick(double mouseX, double mouseY) {
        if (!Config.IS_EMI_LOADED) return null;

        try {
            var interaction = EmiApi.getHoveredStack((int) Math.floor(mouseX), (int) Math.floor(mouseY), false);
            if (interaction == null || interaction.isEmpty()) return null;

            var ingredient = interaction.getStack();
            if (ingredient == null) return null;

            // 一个 EmiIngredient 可能是"标签"（多个候选），取第一个能转换的
            for (var stack : ingredient.getEmiStacks()) {
                var share = toShare(stack);
                if (share != null) return share;
            }
        } catch (Throwable t) {
            // EMI 版本漂移 / 界面还没就绪：只丢这一层
            LOGGER.warn("[wiwsu] emi pick failed", t);
        }

        return null;
    }

    /**
     * 用 EMI 打开配方页。
     *
     * @return 是否已经交给 EMI 处理；{@code false} 时调用方回退到 JEI 的 focus 逻辑
     */
    public static boolean showRecipes(ShareStack share) {
        if (!Config.IS_EMI_LOADED || share == null || share.isEmpty()) return false;

        try {
            if (share instanceof ItemShare itemShare) {
                // 物品：看"怎么产出它"（和 JEI 那边用 OUTPUT 的口径一致）
                EmiApi.displayRecipes(EmiStack.of(itemShare.stack()));
                return true;
            }
            if (share instanceof FluidShare fluidShare) {
                // 流体也用 displayRecipes（"怎么产出它"），和物品同一语义：
                // 用户点链接要的永远是配方页（R）；没有产出配方时给空页，让他自己按 U
                var fluid = fluidShare.fluid();
                int amount = fluid.getAmount() > 0 ? fluid.getAmount() : 1000;
                EmiApi.displayRecipes(EmiStack.of(fluid.getFluid(), amount));
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[wiwsu] emi showRecipes failed", t);
        }

        return false;
    }

    /** EMI 的成分 → 分享对象；物品优先，其次流体，其它类型不认。 */
    private static ShareStack toShare(EmiStack stack) {
        if (stack == null || stack.isEmpty()) return null;

        try {
            var item = stack.getItemStack();
            if (item != null && !item.isEmpty()) return new ItemShare(item);

            var fluid = stack.getKeyOfType(Fluid.class);
            if (fluid != null) {
                long amount = stack.getAmount();
                int clamped = amount > 0 ? (int) Math.min(Integer.MAX_VALUE, amount) : 1000;
                return new FluidShare(new FluidStack(fluid, clamped));
            }
        } catch (Throwable t) {
            LOGGER.warn("[wiwsu] emi conversion failed", t);
        }

        return null;
    }
}
