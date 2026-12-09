package com.blacktail92.whatiwannashowu.networking;

import com.blacktail92.whatiwannashowu.Config;
import com.blacktail92.whatiwannashowu.client.ShareCache;
import com.blacktail92.whatiwannashowu.integration.EmiCompat;
import com.blacktail92.whatiwannashowu.integration.JeiPlugin;
import com.blacktail92.whatiwannashowu.share.FluidShare;
import com.blacktail92.whatiwannashowu.share.ItemShare;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record OpenJeiPayload(String hash) {
    public static void encode(OpenJeiPayload payload, FriendlyByteBuf buf) {
        buf.writeUtf(payload.hash);
    }

    public static OpenJeiPayload decode(FriendlyByteBuf buf) {
        return new OpenJeiPayload(buf.readUtf());
    }

    public static void handle(OpenJeiPayload payload, Supplier<NetworkEvent.Context> ctx) {
        var context = ctx.get();
        context.enqueueWork(() -> {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                if (!Config.IS_JEI_LOADED) return;

                // 解析必须发生在客户端：hash 指向的是**这台客户端**的 ShareCache
                //（命令只在服务端跑，服务端既没有这张表，也不一定装了配方查看器）。
                var share = ShareCache.get(payload.hash());
                if (share == null) return;

                // 装了 EMI 就先用它：EMI 的 displayRecipes 比 JEI 的 focus 更直接（都是"配方页/R"），
                // 而且 AE/GT 那些界面在 EMI 下也认
                if (Config.IS_EMI_LOADED && EmiCompat.showRecipes(share)) return;

                if (share instanceof ItemShare itemShare) {
                    JeiPlugin.showRecipe(itemShare.stack());
                } else if (share instanceof FluidShare fluidShare) {
                    JeiPlugin.showFluidRecipe(fluidShare.fluid());
                }
            });
        });
        context.setPacketHandled(true);
    }
}
