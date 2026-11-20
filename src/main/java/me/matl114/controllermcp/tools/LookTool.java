package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public final class LookTool implements McpTool {
    @Override
    public String name() {
        return "look";
    }

    @Override
    public String description() {
        return "Set the player's view direction. Absolute: 'yaw' and/or 'pitch' (degrees; yaw 0=south, 90=west, "
                + "180=north, -90=east; pitch -90=up, 90=down). Relative: 'deltaYaw'/'deltaPitch'. Or look at a point: "
                + "'atX','atY','atZ'. Pitch is clamped to [-90, 90] and yaw wrapped to [-180, 180). Returns the "
                + "final client-side orientation and the new crosshair target (the server may still correct it).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .num("yaw", "Absolute yaw").num("pitch", "Absolute pitch")
                .num("deltaYaw", "Relative yaw change").num("deltaPitch", "Relative pitch change")
                .num("atX", "Look-at target X").num("atY", "Look-at target Y").num("atZ", "Look-at target Z")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        boolean at = args.has("atX") || args.has("atY") || args.has("atZ");
        boolean abs = args.has("yaw") || args.has("pitch");
        boolean rel = args.has("deltaYaw") || args.has("deltaPitch");
        if ((at ? 1 : 0) + (abs ? 1 : 0) + (rel ? 1 : 0) != 1) {
            throw new ToolException("Use exactly one of: yaw/pitch, deltaYaw/deltaPitch, or atX/atY/atZ");
        }
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            ClientPlayerEntity p = Json.requirePlayer(client);
            float yaw = p.getYaw();
            float pitch = p.getPitch();
            if (at) {
                Vec3d eye = p.getEyePos();
                double dx = args.requireDbl("atX") - eye.x;
                double dy = args.requireDbl("atY") - eye.y;
                double dz = args.requireDbl("atZ") - eye.z;
                double h = Math.sqrt(dx * dx + dz * dz);
                yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
                pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
            } else if (abs) {
                yaw = (float) args.dbl("yaw", yaw);
                pitch = (float) args.dbl("pitch", pitch);
            } else {
                yaw += (float) args.dbl("deltaYaw", 0);
                pitch += (float) args.dbl("deltaPitch", 0);
            }
            yaw = MathHelper.wrapDegrees(yaw);
            pitch = MathHelper.clamp(pitch, -90f, 90f);
            p.setYaw(yaw);
            p.setPitch(pitch);
            p.setHeadYaw(yaw);
            p.setBodyYaw(yaw);
            p.lastYaw = yaw;
            p.lastPitch = pitch;
            // Refresh the crosshair target immediately so the response reflects the new view.
            client.gameRenderer.updateCrosshairTarget(1.0f);
            JsonObject o = new JsonObject();
            o.addProperty("yaw", p.getYaw());
            o.addProperty("pitch", p.getPitch());
            o.addProperty("facing", p.getHorizontalFacing().asString());
            o.add("target", Json.hit(client.crosshairTarget, client.world));
            return o;
        }));
    }
}
