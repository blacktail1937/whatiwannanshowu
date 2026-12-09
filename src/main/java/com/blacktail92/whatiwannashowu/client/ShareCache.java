package com.blacktail92.whatiwannashowu.client;

import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.logging.LogUtils;
import org.apache.commons.codec.digest.DigestUtils;
import org.slf4j.Logger;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 分享内容的本地小仓库：{@code hash → 分享本体}。
 *
 * <p>聊天栏里的图标占位只有一个 {@code insertion}（{@code wiwsu:<hash>}）能藏东西 —— 组件
 * 本身没法带一个"流体"，所以渲染时靠这个 hash 把本体取回来。索引同时也用在
 * {@code /wiwsu_lookup} 这条点击链路上。
 *
 * <p>存两层：原始字节（{@link #CACHE}，和网络包同一份格式）和解码后的对象（{@link #DECODED}）。
 * 前者保证 hash 稳定、后者保证每帧重画时不用重复反序列化。
 *
 * <p>点击查配方那条链路（{@code OpenJeiPayload}）也只认这里的 hash，没有第二张表。
 *
 * <p>上限 500 条、LRU：聊天记录滚出可视范围之后就不会再画了，
 * 但玩家可能往回翻，所以不能只留当前这一条。
 */
public final class ShareCache {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final int MAX = 500;

    private static final Map<String, byte[]> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(MAX, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry eldest) {
                    return size() > MAX;
                }
            });

    /**
     * 解码后的副本（{@code hash → ShareStack}），省得聊天栏每一帧都把同一条消息反序列化一遍。
     *
     * <p>聊天栏开着的时候每帧都会重画，如果每次都 {@code ShareStack.fromBytes}（gunzip + 读 NBT），
     * 十几条带图标的链接就是每帧十几次 NBT 解析 —— 大 NBT 物品（满潜影盒）能明显感觉到。
     *
     * <p>和 {@code CACHE} 同容量、同 LRU 策略：这里命中不了就回 {@code CACHE} 里重解一次再回填。
     */
    private static final Map<String, ShareStack> DECODED = Collections.synchronizedMap(
            new LinkedHashMap<>(MAX, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry eldest) {
                    return size() > MAX;
                }
            });

    private ShareCache() {
    }

    /**
     * 把分享塞进缓存，返回它的 hash。
     *
     * @return 空分享（空物品、空气）返回空串，调用方据此决定"不挂图标/不挂点击"
     */
    public static String put(ShareStack share) {
        if (share == null || share.isEmpty()) return "";

        try {
            var bytes = share.toBytes();
            // 取全长：只留前 8 位就是 32 位哈希，分享一多就可能撞
            var hash = DigestUtils.sha1Hex(bytes);

            CACHE.put(hash, bytes);
            // 手上已经有解码好的对象，顺手存一份，省一次解码
            DECODED.put(hash, share);

            return hash;
        } catch (Exception e) {
            // 序列化失败不能让整条消息消失：调用方拿到空串只会少一个图标
            LOGGER.error("Error while caching share.", e);
        }

        return "";
    }

    /**
     * 按 hash 取回分享。
     *
     * @return 没有或读不出来时返回 {@code null}（消息可能是上一个版本发的、或者缓存被 LRU 挤掉了）
     */
    public static ShareStack get(String hash) {
        if (hash == null || hash.isEmpty()) return null;

        var decoded = DECODED.get(hash);
        if (decoded != null) return decoded;

        try {
            var data = CACHE.get(hash);
            if (data != null) {
                var share = ShareStack.fromBytes(data);
                if (share != null) DECODED.put(hash, share); // 回填，下一帧就不用再解了
                return share;
            }
        } catch (Exception e) {
            LOGGER.error("Error while reading cached share.", e);
        }

        return null;
    }

    public static void clear() {
        CACHE.clear();
        DECODED.clear();
    }
}

