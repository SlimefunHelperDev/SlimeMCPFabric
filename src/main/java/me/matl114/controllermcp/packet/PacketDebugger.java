package me.matl114.controllermcp.packet;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import io.netty.util.AttributeKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import me.matl114.controllermcp.tools.Json;
import me.matl114.controllermcp.via.ViaAdapter;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.PacketType;
import net.minecraft.network.state.NetworkState;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Packet capture for the {@code packetdebug} tool, modelled on SlimefunHelper's PacketDebug module: the regex is
 * matched whole-string ({@link Pattern#matches}) against the packet resource name, e.g. {@code move_player_pos},
 * the "Resource" name on minecraft.wiki's Java Edition protocol page.
 *
 * <p>Bytes come from {@link CaptureHandlers} on the client's own connection, on the network side of the protocol
 * translator, so they are the frames actually exchanged with the server, also when ViaFabricPlus translates to
 * another protocol version. Mixins on Minecraft's encoder/decoder only annotate each frame with the native packet
 * it came from / decoded into (same synchronous netty call chain, via thread-locals), which provides the resource
 * name for the regex and the readable field dump. Times use {@link System#nanoTime()}.
 */
public final class PacketDebugger {
    private static final AttributeKey<JsonObject> WIRE_PROTOCOL = AttributeKey.valueOf("controllermcp_wire_protocol");
    private static final ThreadLocal<Native> OUT_NATIVE = new ThreadLocal<>();
    private static final ThreadLocal<Frame> IN_FRAME = new ThreadLocal<>();

    private static volatile Session session;

    private PacketDebugger() {}

    public static final class Rules {
        public boolean in;
        public boolean out;
        public boolean click;
        public String regex;
        public int maxPackets = 5000;
        public int maxBytes = 4096;
        public boolean includeFields = true;
        public boolean includeTranslatorPackets = false;
    }

    private record Native(NetworkState<?> state, Packet<?> packet) {}

    private static final class Session {
        final Rules rules;
        final Pattern pattern;
        final long startMillis = System.currentTimeMillis();
        final long startNanos = System.nanoTime();
        final List<JsonObject> entries = new ArrayList<>();
        final Map<String, Integer> counts = new TreeMap<>();
        final Map<PacketType<?>, Boolean> matchCache = new ConcurrentHashMap<>();
        long seq;
        long dropped;

        Session(Rules rules, Pattern pattern) {
            this.rules = rules;
            this.pattern = pattern;
        }

        boolean matches(PacketType<?> type) {
            return matchCache.computeIfAbsent(type, t -> pattern.matcher(t.id().getPath()).matches());
        }

        synchronized void add(String countKey, JsonObject entry) {
            counts.merge(countKey, 1, Integer::sum);
            if (entries.size() >= rules.maxPackets) {
                dropped++;
                return;
            }
            entry.addProperty("seq", ++seq);
            entries.add(entry);
        }
    }

    /** A wire frame copied by a capture handler, plus the native packet(s) it maps to. */
    static final class Frame {
        final boolean inbound;
        final long nanos = System.nanoTime();
        final long millis = System.currentTimeMillis();
        final int totalLength;
        final byte[] bytes;
        final boolean translated;
        final JsonObject wireProtocol;
        final ChannelPipeline pipeline;
        final List<Native> natives = new ArrayList<>(1);

        private Frame(boolean inbound, int totalLength, byte[] bytes, boolean translated, JsonObject wireProtocol, ChannelPipeline p) {
            this.inbound = inbound;
            this.totalLength = totalLength;
            this.bytes = bytes;
            this.translated = translated;
            this.wireProtocol = wireProtocol;
            this.pipeline = p;
        }

        static Frame of(ByteBuf buf, ChannelPipeline p, boolean inbound) {
            Session s = session;
            int max = s == null ? 0 : s.rules.maxBytes;
            int len = buf.readableBytes();
            byte[] copy = new byte[Math.min(len, max + 5)]; // +5: room for the VarInt packet id
            buf.getBytes(buf.readerIndex(), copy);
            boolean translated = CaptureHandlers.translated(p, inbound);
            return new Frame(inbound, len, copy, translated, wireProtocol(p.channel(), translated), p);
        }
    }

    // ---------------------------------------------------------------- control

    /** Starts (or restarts) capturing. Returns the number of entries discarded from a previous session. */
    public static synchronized long start(Rules rules) {
        Pattern pattern = Pattern.compile(rules.regex == null ? "^$" : rules.regex);
        Session previous = session;
        session = new Session(rules, pattern);
        if (previous == null) return 0;
        synchronized (previous) {
            return previous.entries.size();
        }
    }

    /** Stops capturing and returns everything captured, or null if not running. */
    public static synchronized JsonObject stop() {
        Session s = session;
        session = null;
        if (s == null) return null;
        synchronized (s) {
            JsonObject o = summary(s);
            JsonArray arr = new JsonArray();
            s.entries.forEach(arr::add);
            o.add("packets", arr);
            return o;
        }
    }

    public static JsonObject status() {
        Session s = session;
        if (s == null) {
            JsonObject o = new JsonObject();
            o.addProperty("running", false);
            return o;
        }
        synchronized (s) {
            JsonObject o = summary(s);
            o.addProperty("running", true);
            return o;
        }
    }

    private static JsonObject summary(Session s) {
        JsonObject o = new JsonObject();
        JsonObject rules = new JsonObject();
        JsonArray types = new JsonArray();
        if (s.rules.in) types.add("in");
        if (s.rules.out) types.add("out");
        if (s.rules.click) types.add("click");
        rules.add("types", types);
        rules.addProperty("regex", s.pattern.pattern());
        rules.addProperty("maxPackets", s.rules.maxPackets);
        rules.addProperty("maxBytes", s.rules.maxBytes);
        rules.addProperty("includeFields", s.rules.includeFields);
        rules.addProperty("includeTranslatorPackets", s.rules.includeTranslatorPackets);
        o.add("rules", rules);
        o.addProperty("startedAtMillis", s.startMillis);
        o.addProperty("startNanoTime", s.startNanos);
        o.addProperty("durationMicros", (System.nanoTime() - s.startNanos) / 1_000);
        JsonObject nat = new JsonObject();
        nat.addProperty("name", SharedConstants.getGameVersion().name());
        nat.addProperty("version", SharedConstants.getProtocolVersion());
        o.add("nativeProtocol", nat);
        o.addProperty("captured", s.entries.size());
        o.addProperty("dropped", s.dropped);
        JsonObject counts = new JsonObject();
        s.counts.forEach(counts::addProperty);
        o.add("countsByResource", counts);
        return o;
    }

    static boolean capturingIn() {
        Session s = session;
        return s != null && s.rules.in;
    }

    static boolean capturingOut() {
        Session s = session;
        return s != null && s.rules.out;
    }

    // ---------------------------------------------------------------- native annotations (mixins)

    /** Encoder HEAD: the native packet that the next outbound frame comes from. */
    public static void beginEncode(NetworkState<?> state, Packet<?> packet) {
        if (session != null && state.side() == NetworkSide.SERVERBOUND) {
            OUT_NATIVE.set(new Native(state, packet));
        } else {
            OUT_NATIVE.remove();
        }
    }

    /** Decoder RETURN: native packet decoded from the inbound frame currently being forwarded. */
    public static void onDecoded(NetworkState<?> state, Packet<?> packet) {
        Frame f = IN_FRAME.get();
        if (f != null && state.side() == NetworkSide.CLIENTBOUND) f.natives.add(new Native(state, packet));
    }

    // ---------------------------------------------------------------- frames (capture handlers)

    static void beginInbound(Frame frame) {
        IN_FRAME.set(frame);
    }

    static void endInbound(Frame frame) {
        IN_FRAME.remove();
        Session s = session;
        if (s != null && s.rules.in) commit(s, frame);
    }

    static void onOutboundFrame(Frame frame) {
        Session s = session;
        if (s == null || !s.rules.out) return;
        // Set by the encoder for the packet being written; consumed here so frames the translator writes later
        // on its own are not attributed to it.
        Native n = OUT_NATIVE.get();
        OUT_NATIVE.remove();
        if (n != null) frame.natives.add(n);
        commit(s, frame);
    }

    private static void commit(Session s, Frame f) {
        Native primary = f.natives.isEmpty() ? null : f.natives.get(0);
        if (primary == null ? !s.rules.includeTranslatorPackets : !s.matches(primary.packet().getPacketType())) return;
        String dir = f.inbound ? "in" : "out";
        JsonObject e = new JsonObject();
        e.addProperty("kind", "packet");
        e.addProperty("direction", dir);
        e.addProperty("boundTo", f.inbound ? "client" : "server");
        NetworkState<?> state = primary != null ? primary.state() : currentState(f.pipeline, f.inbound);
        e.addProperty("state", state == null ? null : state.id().getId());
        e.add("wireProtocol", f.wireProtocol);
        e.addProperty("translated", f.translated);
        e.addProperty("timeMillis", f.millis);
        e.addProperty("nanoTime", f.nanos);
        e.addProperty("sinceStartMicros", (f.nanos - s.startNanos) / 1_000);
        int[] id = readVarInt(f.bytes);
        if (id != null) {
            e.addProperty("packetId", id[0]);
            e.addProperty("packetIdHex", String.format(Locale.ROOT, "0x%02X", id[0]));
            int payloadLen = f.totalLength - id[1];
            int keep = Math.min(Math.min(payloadLen, s.rules.maxBytes), f.bytes.length - id[1]);
            e.addProperty("length", payloadLen);
            e.addProperty("data", hex(f.bytes, id[1], keep));
            e.addProperty("dataTruncated", keep < payloadLen);
        } else {
            e.addProperty("packetId", (String) null);
            e.addProperty("note", "Could not read the packet id from the frame");
        }
        String key;
        if (primary != null) {
            PacketType<?> type = primary.packet().getPacketType();
            e.addProperty("nativeResource", type.id().getPath());
            e.addProperty("nativeIdentifier", type.id().toString());
            if (!f.translated) e.addProperty("resource", type.id().getPath());
            e.addProperty("nativeClass", primary.packet().getClass().getName());
            if (s.rules.includeFields) {
                try {
                    e.add("fields", PacketFields.describe(primary.packet()));
                } catch (Throwable t) {
                    e.addProperty("fieldsError", t.toString());
                }
            }
            if (f.natives.size() > 1) {
                JsonArray more = new JsonArray();
                for (Native n : f.natives.subList(1, f.natives.size())) more.add(n.packet().getPacketType().id().getPath());
                e.add("additionalNativePackets", more);
            }
            key = dir + ":" + type.id().getPath();
        } else {
            e.addProperty("nativeResource", (String) null);
            e.addProperty("note", f.inbound
                    ? "Consumed by the protocol translator (no native packet decoded)"
                    : "Generated by the protocol translator (no native packet)");
            key = dir + ":<translator>";
        }
        s.add(key, e);
    }

    private static NetworkState<?> currentState(ChannelPipeline p, boolean inbound) {
        Object h = p.get(inbound ? "decoder" : "encoder");
        return h instanceof NetworkStateHolder holder ? holder.controllermcp$state() : null;
    }

    /** Protocol spoken on this channel: the ViaFabricPlus target when translated, else the native protocol. */
    private static JsonObject wireProtocol(Channel channel, boolean translated) {
        JsonObject cached = channel.attr(WIRE_PROTOCOL).get();
        if (cached != null) return cached;
        JsonObject o = new JsonObject();
        ViaAdapter.Proto proto = null;
        if (translated) {
            ViaAdapter via = ViaAdapter.get();
            if (via != null) proto = via.targetVersionOf(channel);
        }
        if (proto != null) {
            o.addProperty("name", proto.name());
            o.addProperty("version", proto.version());
            o.addProperty("source", "viafabricplus");
        } else {
            o.addProperty("name", SharedConstants.getGameVersion().name());
            o.addProperty("version", SharedConstants.getProtocolVersion());
            o.addProperty("source", "native");
        }
        channel.attr(WIRE_PROTOCOL).set(o);
        return o;
    }

    // ---------------------------------------------------------------- clicks (client thread)

    /** Client hook for ClientPlayerInteractionManager.clickSlot. */
    public static void onClickSlot(int syncId, int slotId, int button, SlotActionType action) {
        Session s = session;
        if (s == null || !s.rules.click) return;
        long now = System.nanoTime();
        JsonObject e = new JsonObject();
        e.addProperty("kind", "click");
        e.addProperty("timeMillis", System.currentTimeMillis());
        e.addProperty("nanoTime", now);
        e.addProperty("sinceStartMicros", (now - s.startNanos) / 1_000);
        e.addProperty("syncId", syncId);
        e.addProperty("slotId", slotId);
        e.addProperty("button", button);
        e.addProperty("actionType", action.name());
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) {
            ScreenHandler handler = client.player.currentScreenHandler;
            e.addProperty("screenHandler", handler.getClass().getName());
            e.addProperty("revision", handler.getRevision());
            if (slotId >= 0 && slotId < handler.slots.size()) {
                e.add("slotStackBefore", Json.item(handler.slots.get(slotId).getStack()));
            }
            e.add("cursorStackBefore", Json.item(handler.getCursorStack()));
        }
        e.addProperty("note", "Client slot click; the resulting serverbound container_click packet is captured as "
                + "'out' when the regex matches it");
        s.add("click:" + action.name(), e);
    }

    // ---------------------------------------------------------------- helpers

    /** @return {value, byteLength} or null if malformed */
    static int[] readVarInt(byte[] b) {
        int value = 0;
        for (int i = 0; i < b.length && i < 5; i++) {
            value |= (b[i] & 0x7F) << (7 * i);
            if ((b[i] & 0x80) == 0) return new int[] {value, i + 1};
        }
        return null;
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static String hex(byte[] data) {
        return hex(data, 0, data.length);
    }

    static String hex(byte[] data, int from, int len) {
        char[] out = new char[Math.max(0, len) * 2];
        for (int i = 0; i < len; i++) {
            byte b = data[from + i];
            out[2 * i] = HEX[(b >> 4) & 0xF];
            out[2 * i + 1] = HEX[b & 0xF];
        }
        return new String(out);
    }
}
