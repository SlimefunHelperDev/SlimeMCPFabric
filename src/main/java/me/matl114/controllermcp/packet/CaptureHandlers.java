package me.matl114.controllermcp.packet;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import java.util.List;

/**
 * Netty handlers that see the wire frames of the client's own connection, placed directly on the network side of
 * the protocol translator: {@code via-decoder}/{@code via-encoder} when ViaFabricPlus is active, otherwise
 * Minecraft's {@code decoder}/{@code encoder}. Frames there are length-stripped and decompressed (pre-encryption),
 * i.e. exactly "VarInt packet id + payload" in the protocol version actually spoken with the server.
 *
 * <pre>
 * inbound : splitter -> [decompress] -> CAPTURE_IN  -> (via-decoder) -> decoder -> packet_handler
 * outbound: encoder -> (via-encoder) -> CAPTURE_OUT -> [compress] -> prepender
 * </pre>
 */
public final class CaptureHandlers {
    public static final String IN = "controllermcp_capture_in";
    public static final String OUT = "controllermcp_capture_out";
    private static final List<String> INBOUND_TRANSLATORS = List.of("via-decoder", "decoder", "inbound_config");
    private static final List<String> OUTBOUND_TRANSLATORS = List.of("via-encoder", "encoder", "outbound_config");

    private CaptureHandlers() {}

    /** (Re)installs both handlers next to the current translator. Safe to call repeatedly. */
    public static void install(Channel channel) {
        if (channel == null) return;
        if (!channel.eventLoop().inEventLoop()) {
            channel.eventLoop().execute(() -> install(channel));
            return;
        }
        ChannelPipeline p = channel.pipeline();
        String in = first(p, INBOUND_TRANSLATORS);
        String out = first(p, OUTBOUND_TRANSLATORS);
        if (in == null || out == null) return; // not a game connection pipeline
        if (p.get(IN) != null) p.remove(IN);
        if (p.get(OUT) != null) p.remove(OUT);
        p.addBefore(in, IN, new Inbound());
        p.addBefore(out, OUT, new Outbound());
    }

    private static String first(ChannelPipeline p, List<String> names) {
        for (String n : names) {
            if (p.get(n) != null) return n;
        }
        return null;
    }

    static boolean translated(ChannelPipeline p, boolean inbound) {
        return p.get(inbound ? "via-decoder" : "via-encoder") != null;
    }

    static final class Inbound extends ChannelInboundHandlerAdapter {
        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (!(msg instanceof ByteBuf buf) || !PacketDebugger.capturingIn()) {
                ctx.fireChannelRead(msg);
                return;
            }
            // Copy before forwarding: the translator/decoder consumes and may release the buffer.
            PacketDebugger.Frame frame = PacketDebugger.Frame.of(buf, ctx.pipeline(), true);
            PacketDebugger.beginInbound(frame);
            try {
                ctx.fireChannelRead(msg); // synchronous: via-decoder -> decoder run inside this call
            } finally {
                PacketDebugger.endInbound(frame);
            }
        }
    }

    static final class Outbound extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof ByteBuf buf && PacketDebugger.capturingOut()) {
                PacketDebugger.onOutboundFrame(PacketDebugger.Frame.of(buf, ctx.pipeline(), false));
            }
            ctx.write(msg, promise);
        }
    }
}
