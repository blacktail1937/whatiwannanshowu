package com.blacktail92.whatiwannashowu.share;

import com.mojang.logging.LogUtils;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 一次"分享"的内容。物品、流体……都继承它，这样上层（取物品、发包、聊天栏展示、点击动作）
 * 只跟这个基类打交道，不用到处写 {@code instanceof ItemStack}。
 *
 * <p><b>这个类会被专用服务端加载</b>：分享包是双向的（客户端 → 服务端 → 客户端），服务端也要反序列化
 * 才能转发。所以这里<b>只能出现两端都有的东西</b>：
 * <ul>
 *   <li>可以：{@code ItemStack}、{@code FluidStack}、{@code Component}、编码解码</li>
 *   <li>不可以：{@code GuiGraphics}、{@code Minecraft}、JEI 类型、客户端的流体纹理扩展</li>
 * </ul>
 * 画图标之类的客户端活儿放在 {@code client/ShareIcons} 里按 {@link #type()} 分发。
 *
 * <p><b>编码格式</b>：类型 id 写在最前面，正文由子类 {@link #writeBody(FriendlyByteBuf)} 写；
 * 序列化成字节数组时整体过一遍 gzip（物品 NBT 可能很大：满内容潜影盒、成书……）。
 * 读的那一侧按类型 id 分发（{@link #read(FriendlyByteBuf)}），所以 {@code write}/{@code read}/
 * {@code toBytes}/{@code fromBytes} 都在这一个类里，和原版 {@code ItemStack#of(...)} 的惯例一致。
 *
 * <p><b>分层</b>（依赖倒置：实现依赖抽象，抽象不认识实现）：
 * <ul>
 *   <li>{@link ShareType} —— 纯类型：id + {@code byId()}，不认识任何类；</li>
 *   <li>{@code ShareStack}（本类）—— 只依赖 {@link ShareType} 和 {@link ShareDecoders}；</li>
 *   <li>{@link ShareDecoders} —— <b>组合根</b>：全项目唯一允许同时认识抽象与实现的地方；</li>
 *   <li>具体实现（子类）—— 只往上看本类。</li>
 * </ul>
 * 新增一种分享类型时，只有 {@link ShareDecoders} 的映射表和一个新子类需要改，高层不用动。
 *
 * <p><b>每一行只画一个图标</b>，所以子类的 {@link #displayName()} 要短。
 */
public abstract class ShareStack {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 这个分享是什么类型。决定接收端用哪套解码器和哪套渲染。 */
    public abstract ShareType type();

    /** 有没有实际内容（空物品、空气之类）；空的不会发出去。 */
    public abstract boolean isEmpty();

    /**
     * 聊天栏里显示的文字，例如 {@code 铁锭}、{@code 水}。
     *
     * <p>注意：这是"链接文字"，不是悬停提示；太长了会把聊天栏撑变形。
     */
    public abstract Component displayName();

    /**
     * 鼠标悬停在链接上时显示的提示。
     *
     * <p>物品可以走原版的 {@code HoverEvent.ItemStackInfo}（有原生物品提示），其余类型只能拼一行
     * {@code HoverEvent.Action.SHOW_TEXT} —— 聊天组件本身没有"流体"这种悬停类型。
     */
    public abstract Component hoverText();

    /**
     * 把"具体内容"写进包里；类型 id 由 {@link #write(FriendlyByteBuf)} 统一写在前面。
     *
     * <p>子类只写自己的正文，不要写类型。
     */
    public abstract void writeBody(FriendlyByteBuf buf);

    /**
     * 把类型 + 正文一起写出去。接收端按 {@link ShareType} 找对应的解码器读正文
     * （分发在 {@link #read(FriendlyByteBuf)} 里）。
     */
    public final void write(FriendlyByteBuf buf) {
        buf.writeByte(this.type().id());
        this.writeBody(buf);
    }

    /**
     * 按类型 id 找对应的解码器（分发在 {@link ShareDecoders} 里，本类不认识任何子类）。
     *
     * @return 读不出来时返回 {@code null}（类型是更新版本才有的、或者数据损坏），
     *         调用方应当降级处理（忽略这条消息），不要抛异常
     */
    public static ShareStack read(FriendlyByteBuf buf) {
        var type = ShareType.byId(buf.readByte());
        return type == null ? null : ShareDecoders.read(type, buf);
    }

    /**
     * 这个分享 → 字节数组（gzip 过）。
     *
     * <p>给"本地缓存"和网络包共用的：{@code ShareItemPayload.nbt} 装的就是这段字节，缓存里存的也是它，
     * 这样点击链接时不必再关心里面到底是物品还是流体。
     */
    public final byte[] toBytes() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        this.write(buf);
        var raw = ByteBufUtil.getBytes(buf);

        try {
            return gzip(raw);
        } catch (Exception e) {
            // 压缩失败就把裸字节发出去：接收端 gunzip 失败会自动当裸数据读（见 fromBytes），
            // 丢压缩总比丢整条分享好
            LOGGER.warn("Failed to gzip the share payload, sending it uncompressed", e);
            return raw;
        }
    }

    /**
     * 字节数组 → {@link ShareStack}。
     *
     * <p>先试 gunzip；不是 gzip（上个版本发的裸数据、或者发送端压缩失败的回退）就按裸数据读。
     * 分享包的类型 id 只有 0/1，不可能撞上 gzip 的魔数 {@code 1F 8B}，所以这样猜是安全的。
     *
     * @return 读不出来时返回 {@code null}（类型不认识 / 数据损坏），调用方要当作"没有分享"处理
     */
    public static ShareStack fromBytes(byte[] data) {
        if (data == null || data.length == 0) return null;

        try {
            byte[] raw;
            try {
                raw = gunzip(data);
            } catch (Exception notGzip) {
                raw = data;
            }

            var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(raw));
            return read(buf);
        } catch (Exception e) {
            LOGGER.warn("Failed to read the share payload", e);
            return null;
        }
    }

    private static byte[] gzip(byte[] data) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        }
        return out.toByteArray();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        try (var in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return in.readAllBytes();
        }
    }
}
