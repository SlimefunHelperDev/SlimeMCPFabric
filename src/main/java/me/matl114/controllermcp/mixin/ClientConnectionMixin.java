package me.matl114.controllermcp.mixin;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import me.matl114.controllermcp.packet.CaptureHandlers;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * packetdebug: installs the capture handlers on the client's own connection only (side CLIENTBOUND); the
 * integrated server's connections in the same JVM are SERVERBOUND and never get them. Priority 2000 so the
 * compression hook runs after ViaFabricPlus has reordered its handlers.
 */
@Mixin(value = ClientConnection.class, priority = 2000)
public abstract class ClientConnectionMixin {
    @Shadow public Channel channel;

    @Shadow
    public abstract NetworkSide getSide();

    @Inject(method = "channelActive", at = @At("RETURN"))
    private void controllermcp$installCapture(ChannelHandlerContext context, CallbackInfo ci) {
        if (getSide() == NetworkSide.CLIENTBOUND) CaptureHandlers.install(channel);
    }

    @Inject(method = "setCompressionThreshold", at = @At("RETURN"))
    private void controllermcp$repositionCapture(int threshold, boolean rejectsBad, CallbackInfo ci) {
        if (getSide() == NetworkSide.CLIENTBOUND) CaptureHandlers.install(channel);
    }
}
