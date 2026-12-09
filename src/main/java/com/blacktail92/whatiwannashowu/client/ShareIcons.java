package com.blacktail92.whatiwannashowu.client;

import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.integration.JeiPlugin;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import org.slf4j.Logger;

/**
 * 把一条分享"画成 16×16 的图标"，供聊天栏复用（按 {@link ShareStack#type()} 分发）。
 *
 * <p>调用方负责把 pose 摆好：这里画在 {@code (0, 0)} 起、16×16 的格子里，
 * 由 {@link #render} 自己缩到 8px（聊天栏文字高度）。
 *
 * <p>物品走原版 {@code renderItem}（附魔光效、染色、3D 模型、BEWLR 全对）；
 * 流体没有原版 API，优先借 JEI 的渲染器，JEI 不可用时降级成"贴图 + 染色"的平面图标。
 */
public final class ShareIcons {
    private static final Logger LOGGER = LogUtils.getLogger();

    private ShareIcons() {
    }

    /**
     * @param x     图标左上角（已经算进当前 pose 的坐标系，也就是聊天栏那套缩放）
     * @param y     同上
     * @param color 文字颜色：alpha 取高 8 位，用来跟着聊天栏一起淡出
     */
    public static void render(GuiGraphics graphics, ShareStack share, float x, float y, int color) {
        float alpha = (color >> 24 & 255) / 255.0F;
        if (alpha <= 0.0F) return;

        var pose = graphics.pose();
        pose.pushPose();
        // 只做"平移到占位处 + 缩放到 8px"：当前 pose 就是这一行文字用的那套变换，
        // 所以不能再往里套一层（早期照抄 Quark 的 mulPoseMatrix 会把聊天栏的变换平方掉，
        // 在整合包里图标会被推到可见范围外，表现成"代码执行了、屏幕上看不见"）。
        pose.translate(x, y, 0.0F);
        pose.scale(0.5F, 0.5F, 0.5F);
        try {
            switch (share.type()) {
                case ITEM -> renderItem(graphics, (ItemShare) share, alpha);
                case FLUID -> renderFluid(graphics, (FluidShare) share, alpha);
            }
        } finally {
            // 淡出用的是原版的 shader 颜色（setColor 就是 RenderSystem.setShaderColor），
            // 一定要恢复成 1，否则后面整屏文字都会跟着变淡
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            pose.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void renderItem(GuiGraphics graphics, ItemShare share, float alpha) {
        var stack = share.stack();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        // 物品丢了就画个屏障，别留个空洞
        graphics.renderItem(stack.isEmpty() ? new ItemStack(Blocks.BARRIER) : stack, 0, 0);
    }

    private static void renderFluid(GuiGraphics graphics, FluidShare share, float alpha) {
        var fluid = share.fluid();
        if (fluid.isEmpty()) return;

        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);

        // ① 借 JEI 的流体渲染器：它知道怎么画满 16×16、也知道该叠哪层贴图
        //   （JEI 没装 / 没初始化时返回 false，且不能无条件引用 JEI 的类，所以先看开关）
        boolean jeiRendered = false;
        try {
            jeiRendered = Config.IS_JEI_LOADED && JeiPlugin.renderFluid(graphics, fluid);
        } catch (Throwable t) {
            LOGGER.warn("[wiwsu] jei fluid render failed", t);
        }

        // 降级路径要用的东西（JEI 画成功就不用它们了）
        var ext = IClientFluidTypeExtensions.of(fluid.getFluid());
        var still = ext.getStillTexture(fluid);
        int tint = ext.getTintColor(fluid);

        if (jeiRendered) return;

        // ② 降级：自己 blit 静态贴图 + 用流体自带 tint 染色（没有流动动画，但至少能认出来）
        if (still == null) return;

        var mc = Minecraft.getInstance();
        var sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(still);

        float r = (tint >> 16 & 255) / 255.0F;
        float g = (tint >> 8 & 255) / 255.0F;
        float b = (tint & 255) / 255.0F;
        // 有些流体类型的 tint 把 alpha 写成 0（它们只在大世界渲染里用，那边不看 alpha），
        // 照抄就会画出一块完全透明的东西。alpha 为 0 时按不透明处理，再乘上聊天栏的淡出 alpha。
        int tintAlpha = (tint >>> 24) & 255;
        if (tintAlpha == 0) tintAlpha = 255;
        float a = tintAlpha / 255.0F * alpha;

        graphics.setColor(r, g, b, a);
        graphics.blit(0, 0, 0, 16, 16, sprite);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
    }
}
