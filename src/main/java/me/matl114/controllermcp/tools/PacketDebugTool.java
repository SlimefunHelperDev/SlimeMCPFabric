package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.regex.PatternSyntaxException;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.packet.PacketDebugger;

public final class PacketDebugTool implements McpTool {
    @Override
    public String name() {
        return "packetdebug";
    }

    @Override
    public String description() {
        return "Packet debugger for the client's own connection. action=start: begin capturing with 'types' (any of "
                + "in = clientbound packets received, out = serverbound packets sent, click = client slot clicks) and "
                + "'regex', matched against the whole packet resource name as on minecraft.wiki's Java Edition protocol "
                + "page (e.g. '^(move_player_.*)$', 'container_click|set_slot', '.*' for everything). Starting again "
                + "replaces the rules and discards earlier captures. action=stop: stop and return every captured entry "
                + "in order. action=status: counts without entries. Bytes are the real wire frames (VarInt packet id + "
                + "payload, after decompression, before encryption) taken on the network side of ViaFabricPlus, so with "
                + "a lower ViaFabricPlus target they are in that protocol version ('wireProtocol', 'translated'). "
                + "Each entry: direction, boundTo, state, wireProtocol, packetId(+hex), length, data (hex payload), "
                + "nativeResource (the client's packet type, used for the regex) and readable 'fields'. Frames that "
                + "ViaFabricPlus generates or consumes without a native packet are included only with "
                + "includeTranslatorPackets=true. Times: timeMillis, nanoTime, sinceStartMicros (System.nanoTime). "
                + "Decode 'data' into protocol fields with tools/decode_packets.py.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "start", "stop", "status")
                .strArray("types", "start: what to capture: in, out, click")
                .str("regex", "start: Java regex, whole match against the packet resource (required for in/out)")
                .integer("maxPackets", "start: entries kept (default 5000, max 100000)")
                .integer("maxBytes", "start: payload bytes kept per packet (default 4096, max 1048576)")
                .bool("includeFields", "start: include the readable field dump (default true)")
                .bool("includeTranslatorPackets", "start: also keep frames ViaFabricPlus generates/consumes (default false)")
                .required("action")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "start", "stop", "status");
        switch (action) {
            case "status" -> {
                return ToolResult.json(PacketDebugger.status());
            }
            case "stop" -> {
                JsonObject o = PacketDebugger.stop();
                if (o == null) throw new ToolException("packetdebug is not running");
                o.addProperty("stopped", true);
                return ToolResult.json(o);
            }
            default -> {
                List<String> types = args.strings("types");
                if (types.isEmpty()) throw new ToolException("start needs 'types' (in, out, click)");
                PacketDebugger.Rules rules = new PacketDebugger.Rules();
                for (String t : types) {
                    switch (t.toLowerCase(Locale.ROOT).trim()) {
                        case "in" -> rules.in = true;
                        case "out" -> rules.out = true;
                        case "click" -> rules.click = true;
                        default -> throw new ToolException("Unknown type '" + t + "'; use in, out, click");
                    }
                }
                rules.regex = args.string("regex", null);
                if ((rules.in || rules.out) && (rules.regex == null || rules.regex.isEmpty())) {
                    throw new ToolException("'regex' is required when capturing in/out packets (e.g. '.*' for all)");
                }
                rules.maxPackets = args.integer("maxPackets", 5000, 1, 100_000);
                rules.maxBytes = args.integer("maxBytes", 4096, 0, 1 << 20);
                rules.includeFields = args.bool("includeFields", true);
                rules.includeTranslatorPackets = args.bool("includeTranslatorPackets", false);
                long discarded;
                try {
                    discarded = PacketDebugger.start(rules);
                } catch (PatternSyntaxException e) {
                    throw new ToolException("Invalid regex: " + e.getDescription() + " near index " + e.getIndex());
                }
                JsonObject o = PacketDebugger.status();
                o.addProperty("started", true);
                o.addProperty("discardedFromPreviousSession", discarded);
                return ToolResult.json(o);
            }
        }
    }
}
