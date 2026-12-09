package com.blacktail92.whatiwannashowu.networking;

import com.blacktail92.whatiwannashowu.client.ClientEvents;
import com.blacktail92.whatiwannashowu.share.ShareStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

public class ClientPacketHandler {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static void handleShareItem(ShareItemPayload payload) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;

        var player = mc.getConnection().getPlayerInfo(payload.senderUUID());
        var senderName = (player != null) ? player.getProfile().getName() : "Player";

        // 整个流程都包起来：反序列化、拼链接（会碰 ShareCache 和配方查看器）、塞聊天栏，
        // 任何一步炸了都只留日志，不能把包处理链带崩
        try {
            // 类型 id 在最前面：物品读成 ItemShare，流体读成 FluidShare
            var share = ShareStack.fromBytes(payload.nbt());
            // 对方装的是更新版本的 mod（类型不认识）、或者数据坏了：直接忽略这条消息
            if (share == null || share.isEmpty()) return;

            var link = ClientEvents.createShareLink(share);
            // 注意这里是 ">"，不带空格：图标占位（3 个空格）必须是整行第一段连续空格，
            // 多一个空格会让图标位置算错、并在图标和名字之间多留一段空隙
            var message = Component.literal("<")
                    .append(Component.literal(senderName))
                    .append(Component.literal(">"))
                    .append(link);

            mc.gui.getChat().addMessage(message, null, GuiMessageTag.system());
        } catch (Exception e) {
            LOGGER.error("Failed to display shared item", e);
        }
    }
}

