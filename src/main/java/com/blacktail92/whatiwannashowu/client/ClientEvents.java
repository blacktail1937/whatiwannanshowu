package com.blacktail92.whatiwannashowu.client;

import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.WhatIWannaShowU;
import com.blacktail92.whatiwannashowu.integration.AeCompat;
import com.blacktail92.whatiwannashowu.integration.EmiCompat;
import com.blacktail92.whatiwannashowu.integration.JeiPlugin;
import com.blacktail92.whatiwannashowu.integration.LdlibCompat;
import com.blacktail92.whatiwannashowu.networking.ModMessages;
import com.blacktail92.whatiwannashowu.networking.ShareItemPayload;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;


@Mod.EventBusSubscriber(modid = WhatIWannaShowU.MODID, value = Dist.CLIENT)
public class ClientEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    /// hotkey for sharing the item in hand or under the cursor
    public static KeyMapping SHARED_KEY;
    /// hotkey for sharing the item  under the crosshair
    public static KeyMapping SHARED_KEY_VIA_AIM_POINT;
    private static long LAST_SHARE_TIME;

    private static boolean hasFocusedTextInput(Screen screen) {
        if (isFocusedTextInput(screen.getFocused())) return true;
        return screen.children().stream().anyMatch(ClientEvents::isFocusedTextInput);
    }

    private static boolean isFocusedTextInput(Object widget) {
        if (widget instanceof EditBox box) return box.isFocused() && box.visible && box.active;
        if (widget instanceof MultiLineEditBox box) return box.isFocused() && box.visible && box.active;
        return false;
    }

    @SubscribeEvent
    static void onScreenKey(ScreenEvent.KeyReleased.Pre event) {
        var mc = Minecraft.getInstance();
        var screen = event.getScreen();
        if (screen == null) return;

        var pressed = InputConstants.getKey(event.getKeyCode(), event.getScanCode());
        if (!SHARED_KEY.isActiveAndMatches(pressed)) return;

        // 门：输入框真的在用（可见 + 可用 + 有焦点）时，普通按键属于"输入"，不当作分享。
        // 隐藏/不可用的输入框不算（锯木机的搜索框就属于这种：隐藏着却抢了焦点）。
        // 带 Ctrl/Alt 的组合键永远放行 —— 它不会往输入框里打字，玩家可以明确表达"我要分享"。
        if (hasFocusedTextInput(screen) || (Config.IS_JEI_LOADED && JeiPlugin.hasKeyboardFocus())) {
            if (!Screen.hasControlDown() && !Screen.hasAltDown()) {
                return;
            }
        }

        var share = resolveShareUnderMouse(mc, screen);

        if (share != null && !share.isEmpty()) {
            sendSharePacket(mc, share);
            event.setCanceled(true);
        }
    }

    /**
     * 取"界面上鼠标下的分享对象"，按优先级依次尝试：
     * <ol>
     *   <li>AE 的界面：直接问 AE "鼠标下是什么"（最准，也避免先拿到 AE 的占位物品）</li>
     *   <li>EMI：通用入口，AE2 / ldlib(GT) 都向它注册了集成</li>
     *   <li>JEI 的界面处理器：各 mod 自己告诉 JEI 的"这里鼠标下是什么"，物品和流体都认</li>
     *   <li>ldlib：GT / ModularUI 界面的控件树</li>
     *   <li>原版槽位：{@code getSlotUnderMouse()}</li>
     *   <li>渲染记录：解决自绘界面（RS 网格、Chipped、Sawmill 中间的列表）</li>
     *   <li>JEI 自己的界面：配方页/物品列表</li>
     * </ol>
     * 最后统一做一次 AE 占位物品的解包（对非 AE 界面无害，作为兜底）。
     *
     * @return 都没有时返回 {@code null}
     */
    private static ShareStack resolveShareUnderMouse(Minecraft mc, Screen screen) {
        ShareStack hit = null;

        var mouse = GuiItemPicker.mouseInGuiSpace(mc);

        // ① AE 的界面（AE 自己知道那一格是什么，不用先拿占位物品再解包）
        if (hit == null && Config.IS_AE2_LOADED) {
            try {
                var share = AeCompat.pick(screen, mouse[0], mouse[1]);
                if (share != null && !share.isEmpty()) hit = share;
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] ae layer failed", t);
            }
        }

        // ② EMI（如果装了）
        if (hit == null && Config.IS_EMI_LOADED) {
            try {
                var share = EmiCompat.pick(mouse[0], mouse[1]);
                if (share != null && !share.isEmpty()) hit = share;
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] emi layer failed", t);
            }
        }

        // ③ JEI 的界面处理器
        if (hit == null && Config.IS_JEI_LOADED) {
            try {
                var share = JeiPlugin.getScreenIngredientUnderMouse(screen, mouse[0], mouse[1]);
                if (share != null && !share.isEmpty()) hit = share;
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] jei layer failed", t);
            }
        }

        // ④ ldlib（GT / ModularUI 界面）
        if (hit == null && Config.IS_LDLIB_LOADED) {
            try {
                var share = LdlibCompat.pick(screen, mouse[0], mouse[1]);
                if (share != null && !share.isEmpty()) hit = share;
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] ldlib layer failed", t);
            }
        }

        // ⑤ 原版槽位
        if (hit == null && screen instanceof AbstractContainerScreen<?> container) {
            var slot = container.getSlotUnderMouse();
            if (slot != null && !slot.getItem().isEmpty()) {
                hit = new ItemShare(slot.getItem());
            }
        }

        // ⑥ 这一帧界面上画出来的物品（流体不会走到这里 —— 它们不是 renderItem 画出来的）
        if (hit == null) {
            try {
                var picked = GuiItemPicker.pickUnderMouse(mouse[0], mouse[1]);
                if (!picked.isEmpty()) hit = new ItemShare(picked);
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] render-record layer failed", t);
            }
        }

        // ⑦ JEI 自己的界面：配方页/物品列表（物品）→ 配方页（流体）→ 物品列表（不限类型）
        if (hit == null && Config.IS_JEI_LOADED) {
            try {
                var fromJeiUi = JeiPlugin.getStackUnderMouse();
                if (!fromJeiUi.isEmpty()) hit = new ItemShare(fromJeiUi);

                if (hit == null) {
                    var fromRecipeFluid = JeiPlugin.getRecipeFluidUnderMouse();
                    if (fromRecipeFluid != null && !fromRecipeFluid.isEmpty()) hit = fromRecipeFluid;
                }

                if (hit == null) {
                    var fromList = JeiPlugin.getListIngredientUnderMouse();
                    if (fromList != null && !fromList.isEmpty()) hit = fromList;
                }
            } catch (Throwable t) {
                LOGGER.warn("[wiwsu] jei-legacy layer failed", t);
            }
        }

        // 后处理：如果命中的是 AE 的"占位物品"，换成它包着的真东西（流体/物品）
        return unwrapAePlaceholder(hit);
    }

    @SubscribeEvent
    static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        var mc = Minecraft.getInstance();
        var inWorld = mc.screen == null && mc.player != null;

        while (SHARED_KEY.consumeClick()) {
            if (inWorld) {
                var stack = mc.player.getMainHandItem();
                if (!stack.isEmpty())
                    sendSharePacket(mc, new ItemShare(stack));
            }
        }

        while (SHARED_KEY_VIA_AIM_POINT.consumeClick()) {
            if (inWorld) {
                var share = shareUnderCrosshair();
                if (share != null && !share.isEmpty()) {
                    sendSharePacket(mc, share);
                }
            }
        }
    }

    @SubscribeEvent
    static void onCliengLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ShareCache.clear();
    }

    static void sendSharePacket(Minecraft mc, ShareStack share) {
        if (mc.player == null) return;
        if (share == null || share.isEmpty()) return;

        var now = System.currentTimeMillis();
        var cooldown = Config.SHARE_COOLDOWN.get();
        if (cooldown > 0 && now - LAST_SHARE_TIME < cooldown) {
            var remaining = (int) Math.ceil((LAST_SHARE_TIME + cooldown - now) / 1000.0);
            mc.player.displayClientMessage(
                    Component.translatable("message.whatiwannashowu.share_cooldown", remaining), true);
            return;
        }
        LAST_SHARE_TIME = now;

        if (mc.getConnection() != null) {
            try {
                // 类型 id 写在最前面，接收端按它决定是读物品还是读流体
                ModMessages.sendToServer(new ShareItemPayload(mc.player.getUUID(), share.toBytes()));
            } catch (Exception e) {
                LOGGER.error("Failed to send share packet", e);
                if (mc.player != null) {
                    mc.player.displayClientMessage(
                            Component.translatable("message.whatiwannashowu.share_failed"), true);
                }
            }
        }
    }

    /**
     * 把一条分享拼成聊天栏里的链接：{@code "[名字]"} + 前面的图标占位。
     *
     * <p>占位里塞的是 {@code wiwsu:<hash>}（见 {@link ChatItemIcons.INSERTION_PREFIX}），而不是物品本体 ——
     * 流体塞不进组件，物品也省得在每个副本里各存一份 NBT。
     */
    public static Component createShareLink(ShareStack share) {
        // 悬停：物品仍然走原版的 SHOW_ITEM（有原生物品提示、能显示附魔/耐久）；
        // 其余类型（流体）聊天组件没有原生悬停类型，只能拼一段文字
        HoverEvent hover;
        if (share instanceof ItemShare itemShare) {
            hover = new HoverEvent(HoverEvent.Action.SHOW_ITEM, new HoverEvent.ItemStackInfo(itemShare.stack()));
        } else {
            hover = new HoverEvent(HoverEvent.Action.SHOW_TEXT, shareHoverText(share));
        }

        // 图标本体存进缓存，占位只带 hash。空分享（空气之类）拿不到 hash，占位就不带 insertion、也不挂点击
        var hash = ShareCache.put(share);

        // 图标占位：分享本体藏在占位空格的样式里，渲染时由 ChatItemIcons 读回来
        //（和 Quark 一样的做法）。占位自带左侧间隙，所以调用方的发送者前缀不要再带空格，
        // 否则整段连续空格会变长、图标和物品名之间的间隙跟着变大。
        // 关掉 renderItemsInChat 时就完全不加占位，消息退化成普通的 "[名字]" 链接，
        // 但玩家名和名字之间仍然要留一个空格。
        var link = Component.empty();
        if (Config.RENDER_ITEMS_IN_CHAT.get()) {
            link.append(Component.literal(ChatItemIcons.PLACEHOLDER)
                    .withStyle(style -> {
                        var updateStyle = style;
                        if (!hash.isEmpty()) {
                            updateStyle = updateStyle.withInsertion(ChatItemIcons.INSERTION_PREFIX + hash);
                        }
                        return updateStyle.withHoverEvent(hover);
                    }));
        } else {
            link.append(Component.literal(" "));
        }

        return link
                .append(Component.literal("[")
                        .append(shareDisplayName(share))
                        .append("]")
                        .withStyle(style -> {
                            var updateStyle = style;
                            // 稀有度颜色只有物品有；流体保持默认白色
                            if (share instanceof ItemShare itemShare) {
                                updateStyle = itemShare.stack().getRarity().getStyleModifier().apply(updateStyle);
                            }

                            // 点击查配方：图标和点击用**同一个** ShareCache hash（物品和流体都挂），
                            // 客户端收到 /wiwsu_lookup 后由 OpenJeiPayload 按分享类型决定显示物品配方还是流体配方。
                            // 配方查看器没装时不挂：命令根本不会注册，点了只会弹 "Unknown command"。
                            if (Config.IS_JEI_LOADED && !hash.isEmpty()) {
                                updateStyle = updateStyle.withClickEvent(
                                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/wiwsu_lookup " + hash)
                                );
                            }

                            return updateStyle
                                    .withUnderlined(true)
                                    .withHoverEvent(hover);
                        }));
    }

    /**
     * 后处理：AE 的"占位物品"换成真正的内容。
     *
     * <p>AE 终端把流体塞进原版槽位时用的是占位物品（{@code item.ae2.wrapped_generic_stack}），
     * 所以不管哪一层先命中，只要结果还是个 {@link ItemShare}，就再问一次 AE 能不能解包
     * （{@link AeCompat#unwrap}：不是占位物品会直接返回 null，原样保留）。
     *
     * <p>这不是一层新的取物来源，只是"拿到物品之后的解包"。
     */
    private static ShareStack unwrapAePlaceholder(ShareStack share) {
        if (!Config.IS_AE2_LOADED) return share;
        if (!(share instanceof ItemShare itemShare)) return share;

        try {
            var unwrapped = AeCompat.unwrap(itemShare.stack());
            if (unwrapped != null && !unwrapped.isEmpty()) return unwrapped;
        } catch (Throwable t) {
            LOGGER.warn("[wiwsu] ae unwrap failed", t);
        }

        return share;
    }

    /**
     * 链接里显示的名字。
     *
     * <p><b>物品</b>：取 {@code ItemStack#getTooltipLines(player, TooltipFlag)} 的<b>第一行</b>，
     * 而不是 {@code getHoverName()}。
     * 原因：原版这个 API 会把 mod 的 {@code appendHoverText} 一起跑一遍；有些 mod（例如 AE 把资源
     * 包成"占位物品"时）真名是在 tooltip 阶段才解包出来的，{@code getHoverName()} 只能给到包装名
     * （聊天栏里出现过 {@code Wrapped Generic Stack}）。这是**原版 API**，没有任何 mod 特化。
     *
     * <p>普通物品不受影响：原版 {@code getTooltipLines} 的第一行就是
     * {@code Component.empty().append(getHoverName())}（再叠稀有度样式），和旧行为一致。
     *
     * <p><b>流体</b>：不能用 {@code FluidStack#getDisplayName()} —— 那是
     * {@code FluidType#getDescription} 拼的，AE 包过的流体会显示成包装层名字，改用 JEI 成分助手给的
     * 名字（见 {@link JeiPlugin#fluidDisplayName}）。
     */
    private static Component shareDisplayName(ShareStack share) {
        if (Config.IS_JEI_LOADED && share instanceof FluidShare fluidShare) {
            return JeiPlugin.fluidDisplayName(fluidShare.fluid());
        }

        if (share instanceof ItemShare itemShare) {
            try {
                var player = Minecraft.getInstance().player;
                var lines = itemShare.stack().getTooltipLines(player, TooltipFlag.Default.NORMAL);
                if (lines != null && !lines.isEmpty()) {
                    var first = lines.get(0);
                    if (first != null && !first.getString().isBlank()) return first;
                }
            } catch (Throwable t) {
                // 拿不到就退回 getHoverName()，不能让一条聊天链接因为 tooltip 出错而消失
                LOGGER.warn("[wiwsu] getTooltipLines failed", t);
            }
        }

        return share.displayName();
    }

    /**
     * 非物品分享的悬停文字。
     *
     * <p>流体只显示两行：<b>名字 + 来源 mod 名</b>（{@code §9} 蓝色 + 斜体）。
     * 配方查看器（JEI / GT）能给出的额外信息（State / Temperature / 注册名……）暂时不显示 ——
     * 那些行分散在不同 mod 的 tooltip 注入里，取回来不稳定；名字和 mod 名是任何来源都有的。
     *
     * <p>行间是真的换行字符：原版 tooltip 渲染走 {@code Font#split} →
     * {@code StringSplitter#splitLines}，按换行字符切行，所以会各占一行。
     */
    private static Component shareHoverText(ShareStack share) {
        if (!(share instanceof FluidShare fluidShare)) return share.hoverText();

        var fluid = fluidShare.fluid();
        // 名字和链接文字同源，避免"链接一个名字、悬停另一个名字"
        var name = Config.IS_JEI_LOADED ? JeiPlugin.fluidDisplayName(fluid) : fluid.getDisplayName();

        var hover = Component.empty().append(name);

        var mod = fluidModName(fluid);
        if (mod != null && !mod.isBlank() && !name.getString().contains(mod)) {
            // §9（BLUE）+ 斜体：和原版 tooltip 底部那行 mod 名一致
            hover.append(Component.literal("\n"))
                    .append(Component.literal(mod).withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC));
        }

        return hover;
    }

    /** 流体注册名所在的 mod 的显示名；拿不到就返回 {@code null}（这一行就不显示）。 */
    private static String fluidModName(FluidStack fluid) {
        try {
            var id = ForgeRegistries.FLUIDS.getKey(fluid.getFluid());
            if (id == null) return null;

            return ModList.get().getModContainerById(id.getNamespace())
                    .map(container -> container.getModInfo().getDisplayName())
                    .orElse(id.getNamespace());
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 准星下的分享对象：<b>谁离准星近就取谁</b>（方块或实体），射线全部用原版 API。
     *
     * <p>方块用 {@link Player#pick(double, float, boolean)}（和准星同一次口径）；
     * 实体用 {@link ProjectileUtil#getEntityHitResult}——谓词由调用方传，所以掉落物这种
     * "原版准星选不中但你看得见"的实体也能拿到（原版准星自己传的是 {@code isPickable()}，
     * 把 {@code ItemEntity} 排除掉了）。
     *
     * <p>把方块命中距离当作实体射线的 maxDistance，墙后的实体就自动被排除；于是
     * "有实体命中 ⇒ 它一定比方块近"，直接用它就是"谁近取谁"。
     *
     * <p><b>流体</b>：只读"准星指着的这一格的 {@code FluidState}"，也就是"你看的是什么就是什么"，
     * 一整格按 1000 mB 算；<b>不</b>去碰方块实体、不查 {@code IFluidHandler}（用户明确不要读容器内容）。
     */
    private static ShareStack shareUnderCrosshair() {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        var level = mc.level;
        if (player == null || level == null) return null;

        try {
            float partialTick = mc.getFrameTime();
            var eye = player.getEyePosition(partialTick);
            var look = player.getViewVector(partialTick);
            // 用方块 reach（和 WAILA/Jade 一致），而不是原版的实体 reach(3.0)，
            // 否则会出现"WAILA 有 tips、按 V 却没反应"
            double reach = mc.gameMode == null ? 0.0D : mc.gameMode.getPickRange();
            var end = eye.add(look.scale(reach));

            // 原版准星（player.pick）只对方块做射线，会直接穿过水面打到水底，
            // 于是"看着湖面却分享到湖底的沙子"。换成 ClipContext.Fluid.ANY：
            // 射线会在水面/岩浆面上停下，命中位置就是我们看到的那一格。
            var blockHit = level.clip(new ClipContext(eye, end,
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));

            boolean hasBlock = blockHit.getType() != HitResult.Type.MISS;
            double blockDistSq = hasBlock ? eye.distanceToSqr(blockHit.getLocation()) : Double.MAX_VALUE;

            var box = player.getBoundingBox().expandTowards(look.scale(reach)).inflate(1.0D);
            // 注意：ProjectileUtil 最后一个参数是"平方距离"，别直接把 reach 传进去
            var entityHit = ProjectileUtil.getEntityHitResult(player, eye, end, box,
                    e -> canTarget(player, e), Math.min(reach * reach, blockDistSq));

            if (entityHit == null) {
                // 兜底：掉落物的碰撞箱只有 0.25（EntityType.ITEM 注册成 sized(0.25F, 0.25F)），
                // 而它的模型渲染时又被抬高了 0.25~0.45 格（ItemEntityRenderer），
                // 只strictly按原版箱子打，必须瞄模型下围才选中。这里照 Jade 的做法给小箱子加宽容。
                entityHit = generousItemHit(player, eye, end, box, Math.min(reach * reach, blockDistSq));
            }

            if (entityHit != null) {
                var stack = itemOf(entityHit.getEntity());
                if (!stack.isEmpty()) return new ItemShare(stack);
                // 最近的是实体但它没有物品形态（比如插着的箭）→ 落回方块/流体
            }

            if (hasBlock) {
                var pos = blockHit.getBlockPos();

                // ① 这一格有物品形态就分享物品：含水楼梯/台阶（waterlogged）和刚好露出水面的
                //    水草/海带都落在这一支；getCloneItemStack = 原版中键选取方块的行为。
                var clone = level.getBlockState(pos).getCloneItemStack(blockHit, level, pos, player).copy();
                if (!clone.isEmpty()) return new ItemShare(clone);

                // ② 没有物品形态才看流体：水/岩浆这种方块本身没有对应物品，
                //    射线停在它们液面上，这一格就是玩家看到的那片液体（一整格按 1000 mB）。
                var fluid = level.getFluidState(pos);
                if (!fluid.isEmpty()) return fluidShareOf(fluid);
            }
        } catch (Throwable t) {
            // 世界侧取物失败就什么都不发生（不弹提示、不发包）
            LOGGER.warn("[wiwsu] crosshair pick failed", t);
        }

        return null;
    }

    /**
     * 一格流体 → 分享对象。
     *
     * <p>流动的水/岩浆会归一成水源（{@code FlowingFluid#getSource()}），
     * 否则分享出去的名字/图标会变成"Flowing Water"，和玩家看到的那片水对不上。
     */
    private static ShareStack fluidShareOf(FluidState state) {
        var fluid = state.getType();
        if (fluid instanceof FlowingFluid flowing) {
            fluid = flowing.getSource();
        }
        return new FluidShare(new FluidStack(fluid, 1000));
    }

    /**
     * 排除自己、自己骑的东西、旁观者、已移除和隐形的实体（口径和 Jade 基本一致）。
     */
    private static boolean canTarget(Player player, Entity entity) {
        return entity != player
                && !entity.isRemoved()
                && !entity.isSpectator()
                && entity != player.getVehicle()
                && !entity.isInvisibleTo(player);
    }

    /**
     * 只针对掉落物的"宽容"检测：原版箱子太小且和模型错位，把 0.25 的箱子撑到 0.3 下限再求交
     * （Jade 的做法，见其 RayTracing）。只在原版 API 什么都没打中时才作为兜底调用，
     * 所以不会影响方块、生物、展示框这些手感。
     */
    private static EntityHitResult generousItemHit(Player player, Vec3 eye, Vec3 end, AABB searchBox,
                                                   double maxDistSq) {
        EntityHitResult best = null;
        double bestDist = maxDistSq;

        for (var entity : player.level().getEntities(player, searchBox, e -> e instanceof ItemEntity)) {
            var box = entity.getBoundingBox();
            if (box.getSize() < 0.3D) box = box.inflate(0.3D);

            var clip = box.clip(eye, end);
            if (clip.isEmpty()) continue;

            double dist = eye.distanceToSqr(clip.get());
            if (dist < bestDist) {
                bestDist = dist;
                best = new EntityHitResult(entity, clip.get());
            }
        }

        return best;
    }

    /**
     * 实体对应的"物品形态"；拿不到就返回空栈（调用方会继续看下一个实体）。
     */
    private static ItemStack itemOf(Entity entity) {
        if (entity instanceof ItemEntity itemEntity) {
            return itemEntity.getItem().copy();   // 地上的掉落物：就是它本身
        }
        // 展示框 → 框里的物品；船 / 矿车 / 盔甲架 → 本体；生物 → 刷怪蛋；其余 → null
        var pickResult = entity.getPickResult();
        return pickResult == null ? ItemStack.EMPTY : pickResult;
    }
}






