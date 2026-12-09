package com.blacktail92.whatiwannashowu.integration;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.AEBaseScreen;
import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

/**
 * AE2 取物适配：直接问 AE 的界面"鼠标下是什么"，外加"占位物品"解包兜底。
 *
 * <p>AE 终端把非物品资源（流体、气体……）塞进原版槽位时，用的是占位物品
 * {@code item.ae2.wrapped_generic_stack}；槽位里拿到的 {@code ItemStack} 只是那个壳，
 * 真数据在它的 NBT 里。所以有两条路：
 * <ol>
 *   <li>{@link #pick}：在 AE 自己的界面上（{@link AEBaseScreen}）直接调
 *       {@code getStackUnderMouse}，拿到的是 AE 眼里真正的东西 —— 最准，优先用；</li>
 *   <li>{@link #unwrap}：不在 AE 界面（或者界面没给东西）时，对拿到的物品做一次解包
 *       （{@link GenericStack#isWrapped} / {@link GenericStack#unwrapItemStack}），作为兜底。</li>
 * </ol>
 *
 * <p>只在 {@link Config#IS_AE2_LOADED} 为真时被调用：这个类引用了 AE 的类型，
 * AE2 缺席时不能被加载。
 */
public final class AeCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private AeCompat() {
    }

    /**
     * 问 AE 的界面："鼠标下是什么？"（只在 AE 的 GUI 里有意义）
     *
     * <p>异常直接抛给调用方（那里已经有 {@code catch (Throwable)} + 日志），这里不再重复兜。
     *
     * @return 没有时返回 {@code null}（调用方继续往下一层兜底）
     */
    public static ShareStack pick(Screen screen, double mouseX, double mouseY) {
        if (!Config.IS_AE2_LOADED) return null;
        if (!(screen instanceof AEBaseScreen<?> aeScreen)) return null;

        var withBounds = aeScreen.getStackUnderMouse(mouseX, mouseY);
        if (withBounds == null) return null;

        var generic = withBounds.stack();
        if (generic == null || generic.what() == null) return null;

        return fromGeneric(generic);
    }

    /**
     * 如果这个 {@code ItemStack} 是 AE 的占位物品，就解包成真正的分享对象。
     *
     * @return 解出来的分享对象；不是占位物品 / 解不出来时返回 {@code null}（调用方保留物品）
     */
    public static ShareStack unwrap(ItemStack stack) {
        if (!Config.IS_AE2_LOADED || stack == null || stack.isEmpty()) return null;

        try {
            if (!GenericStack.isWrapped(stack)) return null;

            var generic = GenericStack.unwrapItemStack(stack);
            if (generic == null || generic.what() == null) return null;

            return fromGeneric(generic);
        } catch (Throwable t) {
            // AE 版本漂移 / NBT 损坏：只放弃解包，调用方保留原来的物品
            LOGGER.warn("[wiwsu] ae unwrap failed", t);
            return null;
        }
    }

    /** {@code GenericStack}（AE 的"资源 + 数量"）→ 我们的分享对象。 */
    private static ShareStack fromGeneric(GenericStack generic) {
        // 流体：AE 的 amount 经常是 0。必须先补到 1000 再 toStack —— Forge 的
        // FluidStack#isEmpty() 在 amount<=0 时就是 true，拿 toStack(0) 去判空会直接返回 null。
        if (generic.what() instanceof AEFluidKey key) {
            int amount = (int) generic.amount();
            if (amount <= 0) amount = 1000;
            var fluid = key.toStack(amount);
            if (fluid.isEmpty()) return null;   // 补到 1000 还是空，说明流体本身有问题
            return new FluidShare(fluid);
        }

        // AE 包装的物品：AEItemKey#toStack() 给的是一格物品，没有 amount 的问题
        if (generic.what() instanceof AEItemKey key) {
            var inner = key.toStack();
            if (!inner.isEmpty()) return new ItemShare(inner);
        }

        return null;
    }
}
