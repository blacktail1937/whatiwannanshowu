package com.blacktail92.whatiwannashowu.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/**
 * 在聊天栏里画分享图标（物品、流体都走这里）。
 *
 * <p>做法照搬 Quark 的 ItemSharingModule：消息文本里放几个空格当占位，分享本体<b>不</b>塞进
 * 组件里（流体根本塞不进去），而是把它的缓存 hash 藏在占位空格的 {@link Style#getInsertion()}
 * 里（{@code wiwsu:<hash>}）。渲染时扫这一行的 {@link FormattedCharSequence}，撞到
 * "两个连续空格"就把它们前面的文字宽度算出来，在那个位置按 hash 把本体取回来画。
 *
 * <p>这样做的最大好处：物品走的是原版物品渲染管线，所以附魔光效、染色、多图层、3D 模型、BEWLR
 * 全都是对的 —— 而不是一张扁平贴图；同一套机制顺带把流体也接上了。
 */
public final class ChatItemIcons {
    /**
     * 图标占位：1 个空格（左侧间隙）+ 2 个空格（图标本体 8px）+ 1 个空格（右侧间隙）。
     *
     * <p>左侧间隙写进占位里，而不是靠消息前缀里那个空格：整行第一段连续空格就是从占位这里
     * 开始的，图标画在空格段起点右移 {@link #ICON_OFFSET_SPACES} 个空格处，于是物品图标和
     * 玩家名、物品名之间各留一个空格（4px）。这样写死以后，前缀带不带空格都不会把右侧间隙挤没。
     */
    public static final String PLACEHOLDER = "    ";

    /**
     * 占位空格的 insertion 前缀：后面接 {@link ShareCache} 的 hash。
     *
     * <p>用 insertion 是因为 {@link Style} 上只有这一个"看不见、又会跟着行内字符一起被扫到"的字段。
     */
    public static final String INSERTION_PREFIX = "wiwsu:";

    /**
     * 图标相对"连续空格段起点"的偏移（单位：空格）。1 个空格 = 左侧间隙 4px。
     */
    private static final int ICON_OFFSET_SPACES = 1;

    private ChatItemIcons() {
    }

    /**
     * 由 GuiGraphicsMixin 在每次画一行文字前调用。
     *
     * <p>这里<b>不判断</b> {@code renderItemsInChat} 开关：那个开关只决定"新分享的消息带不带
     * 图标占位"，已经在聊天栏里的消息（占位还在文字里）应该继续显示图标，否则一关开关老消息的
     * 图标就全没了。
     */
    public static void renderItemForLine(GuiGraphics guiGraphics, FormattedCharSequence sequence,
                                         float x, float y, int color) {
        var mc = Minecraft.getInstance();
        var before = new StringBuilder();

        sequence.accept((index, style, character) -> {
            int length = before.length();
            // before 已经积累到"两个连续空格"了 —— 再往前的两个空格就是图标占位。
            // 这里只看最后两个字符，别每个字符都 toString()：这个函数每次画文字都会被调用
            if (length >= 2 && before.charAt(length - 1) == ' ' && before.charAt(length - 2) == ' ') {
                render(mc, guiGraphics, before.substring(0, length - 2), x, y, style, color);
                return false; // 一行只画一个图标
            }
            before.append((char) character);
            return true;
        });
    }

    private static void render(Minecraft mc, GuiGraphics guiGraphics, String before,
                               float x, float y, Style style, int color) {
        var insertion = style.getInsertion();
        // 没有 insertion 的连续空格不是我们放的（玩家自己打了两个空格、别的 mod 的消息……）
        if (insertion == null || !insertion.startsWith(INSERTION_PREFIX)) return;

        var share = ShareCache.get(insertion.substring(INSERTION_PREFIX.length()));
        // 缓存被 LRU 挤掉、或者是上一个版本发的消息：跳过，不画也不崩
        if (share == null || share.isEmpty()) return;

        // 空格段起点 + 左侧间隙：图标落在左侧 1 个空格之后，右侧自然还剩 1 个空格
        float shift = mc.font.width(before) + ICON_OFFSET_SPACES * mc.font.width(" ");

        ShareIcons.render(guiGraphics, share, shift + x, y, color);
    }
}
