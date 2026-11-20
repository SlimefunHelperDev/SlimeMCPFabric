package me.matl114.controllermcp.mixin;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import me.matl114.controllermcp.packet.NetworkStateHolder;
import me.matl114.controllermcp.packet.PacketDebugger;
import net.minecraft.network.handler.EncoderHandler;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.state.NetworkState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * packetdebug: tells the capture handler which native packet the next outbound frame comes from. Encoding and the
 * following translator/capture handlers run synchronously on the event loop, so a thread-local suffices. It is not
 * cleared at RETURN because MessageToByteEncoder forwards the buffer only after encode() returns; the capture
 * handler consumes it.
 */
@Mixin(EncoderHandler.class)
public abstract class EncoderHandlerMixin implements NetworkStateHolder {
    @Shadow @Final private NetworkState<?> state;

    @Override
    public NetworkState<?> controllermcp$state() {
        return state;
    }

    @Inject(
            method = "encode(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/packet/Packet;Lio/netty/buffer/ByteBuf;)V",
            at = @At("HEAD"))
    private void controllermcp$begin(ChannelHandlerContext ctx, Packet<?> packet, ByteBuf buf, CallbackInfo ci) {
        PacketDebugger.beginEncode(state, packet);
    }
}
