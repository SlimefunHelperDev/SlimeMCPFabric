package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.via.ViaAdapter;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ServerInfo;

public final class ConnectionTool implements McpTool {
    @Override
    public String name() {
        return "connection";
    }

    @Override
    public String description() {
        return "Connection status: whether the client is in a world, singleplayer or multiplayer, the connected "
                + "server (name/address/brand/player count), the current screen, and the current target protocol "
                + "version. With ViaFabricPlus the target protocol comes from it (source=viafabricplus); otherwise "
                + "the native client protocol is reported (source=native). The target protocol is what the client "
                + "speaks, not a verified server version.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object().build();
    }

    @Override
    public ToolResult call(Args args) {
        JsonObject out = ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            JsonObject o = new JsonObject();
            boolean inWorld = client.world != null && client.player != null;
            o.addProperty("inWorld", inWorld);
            o.addProperty("singleplayer", client.isInSingleplayer());
            ClientPlayNetworkHandler nh = client.getNetworkHandler();
            o.addProperty("connected", nh != null);
            ServerInfo server = client.getCurrentServerEntry();
            if (server != null) {
                JsonObject s = new JsonObject();
                s.addProperty("name", server.name);
                s.addProperty("address", server.address);
                o.add("server", s);
            }
            if (nh != null) {
                if (nh.getBrand() != null) o.addProperty("serverBrand", nh.getBrand());
                o.addProperty("playerListSize", nh.getPlayerList().size());
                try {
                    o.addProperty("remoteAddress", String.valueOf(nh.getConnection().getAddress()));
                } catch (Throwable ignored) {
                    // not all connections expose an address
                }
            }
            if (client.world != null) o.addProperty("dimension", Json.dimension(client.world));
            o.addProperty("screen", client.currentScreen == null ? null : client.currentScreen.getClass().getName());
            o.add("targetProtocol", targetProtocol());
            JsonObject nat = new JsonObject();
            nat.addProperty("name", SharedConstants.getGameVersion().name());
            nat.addProperty("version", SharedConstants.getProtocolVersion());
            o.add("nativeProtocol", nat);
            return o;
        });
        return ToolResult.json(out);
    }

    static JsonObject targetProtocol() {
        JsonObject t = new JsonObject();
        ViaAdapter via = ViaAdapter.get();
        if (via != null) {
            try {
                ViaAdapter.Proto p = via.getTargetVersion();
                t.addProperty("name", p.name());
                t.addProperty("version", p.version());
                t.addProperty("source", "viafabricplus");
                return t;
            } catch (RuntimeException e) {
                t.addProperty("viaError", String.valueOf(e.getCause() != null ? e.getCause() : e));
            }
        }
        t.addProperty("name", SharedConstants.getGameVersion().name());
        t.addProperty("version", SharedConstants.getProtocolVersion());
        t.addProperty("source", "native");
        String reason = ViaAdapter.unavailableReason();
        if (reason != null) t.addProperty("note", reason);
        return t;
    }
}
