package com.blacktail92.whatiwannashowu.integration;

import com.blacktail92.whatiwannashowu.WhatIWannaShowU;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.logging.LogUtils;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.forge.ForgeTypes;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.fluids.FluidStack;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@mezz.jei.api.JeiPlugin
public class JeiPlugin implements IModPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static IJeiRuntime JEI_RUNTIME;

    @Override
    public @NotNull ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(WhatIWannaShowU.MODID, "jei_plugin");
    }

    @Override
    public void onRuntimeAvailable(@NotNull IJeiRuntime runtime) {
        JEI_RUNTIME = runtime;
    }

    /**
     * 查配方前要不要把流体归一化成"只要种类 + 1000 mB"。
     *
     * <p>JEI 匹配成分时会把整个 {@code FluidStack} 的 unique id 算进去（含 NBT / 数据组件），
     * AE 这类 mod 包出来的流体常常带自己的 tag，带着它去匹配就可能一条都对不上。
     */
    private static final boolean NORMALIZE_FLUID_FOR_JEI = true;

    public static void showRecipe(ItemStack stack) {
        if (JEI_RUNTIME != null && !stack.isEmpty()) {
            var recipeGui = JEI_RUNTIME.getRecipesGui();
            recipeGui.show(JEI_RUNTIME.getJeiHelpers().getFocusFactory().createFocus(
                    RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack
            ));
        }
    }

    /**
     * 流体版的查配方：Mekanism 的液体、Create 的流体都在 JEI 里，走同一套 focus 接口。
     *
     * <p>角色固定用 {@code OUTPUT}（"怎么产出它"），**和物品完全一致**：用户点链接要的是
     * "配方页（R）"；某个流体确实没有产出配方时给空页没关系 —— 那是玩家自己按 U 的事，
     * 我们不替他猜。
     *
     * <p>整段包了 try/catch：{@code IRecipesGui#show} 返回 void，失败时只能靠日志留痕。
     */
    public static void showFluidRecipe(FluidStack fluid) {
        if (JEI_RUNTIME == null) return;
        if (fluid.isEmpty()) return;

        // 归一化：只要种类 + 固定数量，丢掉 AE 之类塞进来的 tag（JEI 的成分匹配会看这些）
        var target = NORMALIZE_FLUID_FOR_JEI ? new FluidStack(fluid.getFluid(), 1000) : fluid;

        try {
            var recipeGui = JEI_RUNTIME.getRecipesGui();
            var focus = JEI_RUNTIME.getJeiHelpers().getFocusFactory()
                    .createFocus(RecipeIngredientRole.OUTPUT, ForgeTypes.FLUID_STACK, target);

            recipeGui.show(focus);
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to show the fluid recipe", e);
        }
    }

    /**
     * 流体的"界面显示名"：借 JEI 的成分助手，和它列表/提示里显示的完全一致。
     *
     * <p>为什么不用 {@code FluidStack#getDisplayName()}：那是
     * {@code FluidType#getDescription(...)} 拼出来的，AE 把流体包成通用栈之后它返回的是包装层名字
     * （聊天栏里出现过 {@code [Wrapped Generic Stack]}），而 JEI 那边是解包后的真名。
     */
    public static Component fluidDisplayName(FluidStack fluid) {
        if (JEI_RUNTIME == null) return fluid.getDisplayName();

        try {
            var name = JEI_RUNTIME.getIngredientManager()
                    .getIngredientHelper(ForgeTypes.FLUID_STACK)
                    .getDisplayName(fluid);
            return name == null || name.isBlank() ? fluid.getDisplayName() : Component.literal(name);
        } catch (Exception | LinkageError e) {
            LOGGER.warn("[wiwsu] fluidDisplayName failed", e);
            return fluid.getDisplayName();
        }
    }

    public static ItemStack getStackUnderMouse() {
        if (JEI_RUNTIME != null) {
            return JEI_RUNTIME.getRecipesGui().getIngredientUnderMouse(VanillaTypes.ITEM_STACK)
                    .or(() -> Optional.ofNullable(JEI_RUNTIME.getIngredientListOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK)))
                    .orElse(ItemStack.EMPTY);
        }
        return ItemStack.EMPTY;
    }

    /** JEI 的搜索框当前是不是拿着键盘焦点（那种时候按 g 是在搜索，不是在分享）。 */
    public static boolean hasKeyboardFocus() {
        return JEI_RUNTIME != null && JEI_RUNTIME.getIngredientListOverlay().hasKeyboardFocus();
    }

    /**
     * 问 JEI："这个界面上鼠标下是什么？"——物品和流体都认。
     *
     * <p>{@code IScreenHelper#getClickableIngredientUnderMouse} 会把各 mod 注册的
     * {@code IGuiContainerHandler} / {@code IGlobalGuiHandler} 都过一遍 —— 只要那个界面
     * （例如精炼存储的网格、各种机器的流体槽）自己告诉过 JEI"我这里鼠标下是什么"，我们就能拿到。
     *
     * @return 没有时返回 {@code null}（调用方继续往下一层兜底）
     */
    public static ShareStack getScreenIngredientUnderMouse(Screen screen, double mouseX, double mouseY) {
        if (JEI_RUNTIME == null || screen == null) return null;

        try {
            var iterator = JEI_RUNTIME.getScreenHelper()
                    .getClickableIngredientUnderMouse(screen, mouseX, mouseY)
                    .iterator();
            while (iterator.hasNext()) {
                // 15.20 里 getTypedIngredient() 已标记 @Deprecated(forRemoval)；
                // getIngredient() 是它的等价写法（内部就是委托给 typed ingredient），且未废弃。
                var share = toShare(iterator.next().getIngredient());
                if (share != null) return share;
            }
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to query the ingredient under mouse from JEI", e);
        }

        return null;
    }

    /**
     * 问 JEI："物品列表（右边那一栏）里鼠标下是什么？"——不限类型。
     *
     * <p>必须单独问一次：{@code getClickableIngredientUnderMouse} 只覆盖"界面自己上报的槽位"，
     * JEI 自己的物品列表是悬浮层，不在那套 handler 里；而按类型的查询只认物品，
     * 流体就只能从这个"不限类型"的入口拿到。
     *
     * <p>列表没显示时 JEI 内部会直接返回空，不会给到"看不见的东西"。
     */
    public static ShareStack getListIngredientUnderMouse() {
        if (JEI_RUNTIME == null) return null;

        try {
            var typed = JEI_RUNTIME.getIngredientListOverlay().getIngredientUnderMouse();
            if (typed.isPresent()) return toShare(typed.get().getIngredient());
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to query the ingredient under mouse from the JEI list", e);
        }

        return null;
    }

    /**
     * 问 JEI："配方页上鼠标下是什么流体？"
     *
     * <p>配方页（{@code IRecipesGui}）只提供"按类型"的查询，没有不限类型的入口，
     * 所以物品走 {@link #getStackUnderMouse()}，流体在这里单独问一次。
     */
    public static ShareStack getRecipeFluidUnderMouse() {
        if (JEI_RUNTIME == null) return null;

        try {
            var fluid = JEI_RUNTIME.getRecipesGui()
                    .getIngredientUnderMouse(ForgeTypes.FLUID_STACK)
                    .orElse(FluidStack.EMPTY);
            if (!fluid.isEmpty()) return new FluidShare(fluid);
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to query the fluid under mouse from the JEI recipe screen", e);
        }

        return null;
    }

    /**
     * 借 JEI 的渲染器画一个 16×16 的流体图标。
     *
     * <p>JEI 对每种成分都注册了 {@code IIngredientRenderer}，流体那个（ForgeFluidRenderer）
     * 会画满整格、带上 JEI 自己的贴图选择逻辑，比自己 blit 好看。
     *
     * @return 是否真的画了；{@code false} 时调用方自己降级（JEI 没装 / 没有这个流体的渲染器）
     */
    public static boolean renderFluid(GuiGraphics graphics, FluidStack fluid) {
        if (JEI_RUNTIME == null || fluid.isEmpty()) return false;

        try {
            var renderer = JEI_RUNTIME.getIngredientManager().getIngredientRenderer(ForgeTypes.FLUID_STACK);
            if (renderer == null) return false;

            renderer.render(graphics, fluid);
            return true;
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to render the fluid through JEI", e);
            return false;
        }
    }

    /** JEI 的成分 → 我们的分享对象；不认识的类型（流体以外的）返回 {@code null}。 */
    private static ShareStack toShare(Object ingredient) {
        if (ingredient instanceof ItemStack stack && !stack.isEmpty()) return new ItemShare(stack);
        if (ingredient instanceof FluidStack fluid && !fluid.isEmpty()) return new FluidShare(fluid);
        return null;
    }

    /**
     * 取 JEI 给流体的悬停提示 —— 和它在物品列表 / 配方页里显示的是**同一套**渲染器的 tooltip。
     *
     * <p>我们自己的 {@code FluidShare.hoverText()} 只有一行名字，而 JEI 那边还会带
     * "State: Liquid" / "Temperature: …" / mod 名之类（具体取决于流体类型和 JEI 版本）。
     * 与其自己拼，不如直接借它的渲染器，各版本、各 mod 都对得上。
     *
     * @return 拿不到时退回"只有名字"的那一行
     */
    public static List<Component> fluidTooltip(FluidStack fluid) {
        var fallback = List.of(fluid.getDisplayName());
        if (JEI_RUNTIME == null) return fallback;

        try {
            var renderer = JEI_RUNTIME.getIngredientManager().getIngredientRenderer(ForgeTypes.FLUID_STACK);
            var lines = new ArrayList<Component>();
            // 15.20 里 getTooltip(T, TooltipFlag) 已 @Deprecated(forRemoval)，
            // 走新的 ITooltipBuilder 版本（它才是 JEI 现在真正渲染的那份），自己收一下文字行
            renderer.getTooltip(new TooltipCollector(lines), fluid, TooltipFlag.Default.NORMAL);
            return lines.isEmpty() ? fallback : lines;
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Failed to get fluid tooltip from JEI", e);
            return fallback;
        }
    }

    /**
     * 只收文字行的 {@link ITooltipBuilder}：聊天栏的 {@code SHOW_TEXT} 只能放文字，
     * 图片类的行（储罐预览之类）没有位置摆，直接丢掉。
     *
     * <p>{@code toLegacyToComponents}/{@code removeAll} 在 JEI 里已标记 forRemoval，但它们是接口的
     * 抽象方法，实现类必须写；我们从不调用它们（只走 {@code add}/{@code addAll}），所以抑制那条提示。
     */
    @SuppressWarnings("removal")
    private static final class TooltipCollector implements ITooltipBuilder {
        private final List<Component> lines;

        private TooltipCollector(List<Component> lines) {
            this.lines = lines;
        }

        @Override
        public void add(FormattedText text) {
            this.lines.add(text instanceof Component component ? component : Component.literal(text.getString()));
        }

        @Override
        public void addAll(Collection<? extends FormattedText> texts) {
            texts.forEach(this::add);
        }

        @Override
        public void add(TooltipComponent component) {
            // 图片/富文本行放不进聊天栏悬停，忽略
        }

        @Override
        public void setIngredient(ITypedIngredient<?> typedIngredient) {
            // 只有 JEI 自己的悬停流程需要这个关联，我们只是借它的文字
        }

        @Override
        public List<Component> toLegacyToComponents() {
            return this.lines;
        }

        @Override
        public void removeAll(List<Component> components) {
            this.lines.removeAll(components);
        }
    }
}
