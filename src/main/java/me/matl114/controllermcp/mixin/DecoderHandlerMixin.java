package me.matl114.controllermcp.mixin;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import me.matl114.controllermcp.packet.NetworkStateHolder;
import me.matl114.controllermcp.packet.PacketDebugger;
import net.minecraft.network.handler.DecoderHandler;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.state.NetworkState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** packetdebug: reports the native packet decoded from the inbound frame the capture handler is forwarding. */
@Mixin(DecoderHandler.class)
public abstract class DecoderHandlerMixin implements NetworkStateHolder {
    @Shadow @Final private NetworkState<?> state;

    @Override
    public NetworkState<?> controllermcp$state() {
        return state;
    }

    @Inject(method = "decode", at = @At("RETURN"))
    private void controllermcp$decoded(ChannelHandlerContext ctx, ByteBuf buf, List<Object> out, CallbackInfo ci) {
        if (!out.isEmpty() && out.get(out.size() - 1) instanceof Packet<?> packet) {
            PacketDebugger.onDecoded(state, packet);
        }
    }
}
