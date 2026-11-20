package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.via.ViaAdapter;
import net.minecraft.client.MinecraftClient;

public final class ViaProtocolTool implements McpTool {
    @Override
    public String name() {
        return "via_protocol";
    }

    @Override
    public String description() {
        return "List or select the ViaFabricPlus target protocol (requires ViaFabricPlus; otherwise returns "
                + "available=false). action=list enumerates registered protocol versions; action=get returns the "
                + "current target; action=set resolves 'version' (name like '1.8.x'/'1.20.1' or protocol number "
                + "like '47') against the registry, sets it, reads it back, and reports requiresReconnect when "
                + "already connected (a change normally applies to the next connection).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation (default get)", "list", "get", "set")
                .str("version", "For set: protocol name (e.g. '1.8.x', '1.20.1') or protocol number")
                .bool("revertOnDisconnect", "For set: revert to the previous target on disconnect (if supported)")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", "get", "list", "get", "set");
        ViaAdapter via = ViaAdapter.get();
        if (via == null) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", ViaAdapter.unavailableReason());
            return ToolResult.json(o);
        }
        JsonObject out = ClientThread.call(() -> {
            JsonObject o = new JsonObject();
            o.addProperty("available", true);
            o.addProperty("adapter", via.kind());
            switch (action) {
                case "list" -> {
                    JsonArray arr = new JsonArray();
                    for (ViaAdapter.Proto p : via.listProtocols()) arr.add(proto(p));
                    o.add("protocols", arr);
                    o.addProperty("count", arr.size());
                    o.add("current", proto(via.getTargetVersion()));
                }
                case "get" -> o.add("current", proto(via.getTargetVersion()));
                case "set" -> {
                    String query = args.requireString("version");
                    Object resolved = via.resolve(query);
                    if (resolved == null) {
                        throw new ToolException("Unknown/unsupported protocol version '" + query
                                + "'. Use action=list to see registered versions.");
                    }
                    ViaAdapter.Proto before = via.getTargetVersion();
                    Boolean revert = args.has("revertOnDisconnect") ? args.bool("revertOnDisconnect", false) : null;
                    via.setTargetVersion(resolved, revert);
                    ViaAdapter.Proto after = via.getTargetVersion();
                    o.add("previous", proto(before));
                    o.add("current", proto(after));
                    o.addProperty("applied", after.version() == ViaAdapter.Proto.of(resolved).version());
                    boolean connected = MinecraftClient.getInstance().getNetworkHandler() != null;
                    o.addProperty("connected", connected);
                    o.addProperty("requiresReconnect", connected);
                    if (revert != null && !via.supportsRevertOnDisconnect()) {
                        o.addProperty("note", "revertOnDisconnect is not supported by this ViaFabricPlus build; ignored");
                    }
                }
                default -> throw new ToolException("unreachable");
            }
            return o;
        });
        return ToolResult.json(out);
    }

    private static JsonObject proto(ViaAdapter.Proto p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.name());
        o.addProperty("version", p.version());
        return o;
    }
}
