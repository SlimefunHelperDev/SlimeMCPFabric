package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.control.MineController;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

public final class MineTool implements McpTool {
    @Override
    public String name() {
        return "mine";
    }

    @Override
    public String description() {
        return "Block mining in terms of the vanilla dig protocol (PlayerAction packets). op=start: send one "
                + "START_DESTROY_BLOCK for the target and remember it (no per-tick updates). op=stop: send "
                + "STOP_DESTROY_BLOCK for the current session's position; the server decides whether the block "
                + "breaks (it checks elapsed time against the break speed, see 'estimate.ticksToBreak'). op=auto: "
                + "vanilla mining - start, then update progress every tick (crack overlay, STOP on completion) "
                + "until the block breaks, stop/abort is called, a screen opens, or 'durationMillis' elapses; "
                + "'waitMillis' > 0 makes the call wait for the outcome. op=abort: send ABORT_DESTROY_BLOCK and end "
                + "the session (same as looking away; also aborts vanilla breaking started by the player). "
                + "op=status: current session and the last outcome. Target: x,y,z (+ optional 'side') or, by "
                + "default, the crosshair block. Only one session exists; start/auto replace it. Reach is not "
                + "checked by the client; the server may reject far targets. 'vanilla' (default false) on start/auto "
                + "first turns the player toward the mined face in the same tick (the server does not require it "
                + "for digging).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("op", "Mining primitive", "start", "auto", "stop", "abort", "status")
                .integer("x", "Target block X (default: crosshair block)")
                .integer("y", "Target block Y")
                .integer("z", "Target block Z")
                .enumStr("side", "Face being mined (default: crosshair side, else the face toward the player)",
                        "down", "up", "north", "south", "west", "east")
                .bool("swing", "start: also swing the main hand like vanilla (default true)")
                .integer("durationMillis", "auto: give up (abort) after this long (default/cap maxHoldMillis)")
                .integer("waitMillis", "auto: wait up to this long for the outcome (default 0 = return immediately)")
                .bool("vanilla", "start/auto: turn toward the mined face in this tick first (default false)")
                .required("op")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String op = args.mode("op", null, "start", "auto", "stop", "abort", "status");
        switch (op) {
            case "status" -> {
                return ToolResult.json(ClientThread.call(() -> MineController.get().statusJson()));
            }
            case "stop" -> {
                return ToolResult.json(ClientThread.call(() -> MineController.get().stop()));
            }
            case "abort" -> {
                return ToolResult.json(ClientThread.call(() -> MineController.get().abort("abort requested")));
            }
            case "start" -> {
                boolean swing = args.bool("swing", true);
                boolean vanilla = args.bool("vanilla", false);
                return ToolResult.json(ClientThread.call(() -> {
                    Target t = target(args);
                    JsonObject rot = vanilla ? faceTarget(t) : null;
                    JsonObject r = MineController.get().start(t.pos, t.side, swing);
                    r.addProperty("vanilla", vanilla);
                    if (rot != null) r.add("rotation", rot);
                    return r;
                }));
            }
            default -> {
                long max = ControllerMcpClient.config().maxHoldMillis;
                long duration = Math.min(args.lng("durationMillis", max), max);
                if (duration <= 0) throw new ToolException("'durationMillis' must be positive");
                int waitMillis = args.integer("waitMillis", 0, 0, (int) Math.min(max, Integer.MAX_VALUE));
                boolean vanilla = args.bool("vanilla", false);
                JsonObject[] rot = {null};
                CompletableFuture<JsonObject> done = ClientThread.call(() -> {
                    Target t = target(args);
                    if (vanilla) rot[0] = faceTarget(t);
                    ControlState.get().releaseHold("replaced by mine auto");
                    return MineController.get().auto(t.pos, t.side, duration);
                });
                JsonObject o = new JsonObject();
                o.addProperty("op", "auto");
                o.addProperty("vanilla", vanilla);
                if (rot[0] != null) o.add("rotation", rot[0]);
                if (waitMillis > 0) {
                    try {
                        o.add("result", done.get(waitMillis, TimeUnit.MILLISECONDS));
                        o.addProperty("finished", true);
                        return ToolResult.json(o);
                    } catch (TimeoutException e) {
                        o.addProperty("finished", false);
                    } catch (Exception e) {
                        throw new ToolException("mine auto failed: " + e);
                    }
                } else if (done.isDone()) {
                    o.add("result", done.join());
                    o.addProperty("finished", true);
                    return ToolResult.json(o);
                } else {
                    o.addProperty("finished", false);
                }
                o.add("status", ClientThread.call(() -> MineController.get().statusJson()));
                return ToolResult.json(o);
            }
        }
    }

    private record Target(BlockPos pos, Direction side) {}

    private static JsonObject faceTarget(Target t) {
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        return Rotations.faceBox(p, new net.minecraft.util.math.Box(t.pos), p.getBlockInteractionRange(), true);
    }

    private static Target target(Args args) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = Json.requirePlayer(client);
        Json.requireWorld(client);
        BlockPos pos;
        Direction side = null;
        HitResult hit = client.crosshairTarget;
        BlockHitResult blockHit = hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b : null;
        if (args.has("x") || args.has("y") || args.has("z")) {
            pos = new BlockPos(args.requireInt("x"), args.requireInt("y"), args.requireInt("z"));
            if (blockHit != null && blockHit.getBlockPos().equals(pos)) side = blockHit.getSide();
        } else {
            if (blockHit == null) throw new ToolException("No x,y,z given and the crosshair is not on a block");
            pos = blockHit.getBlockPos();
            side = blockHit.getSide();
        }
        if (args.has("side")) {
            side = Direction.byId(args.string("side", "up").toLowerCase(Locale.ROOT));
            if (side == null) throw new ToolException("Invalid side");
        }
        if (side == null) {
            Vec3d d = player.getEyePos().subtract(Vec3d.ofCenter(pos));
            double ax = Math.abs(d.x), ay = Math.abs(d.y), az = Math.abs(d.z);
            if (ay >= ax && ay >= az) side = d.y > 0 ? Direction.UP : Direction.DOWN;
            else if (ax >= az) side = d.x > 0 ? Direction.EAST : Direction.WEST;
            else side = d.z > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return new Target(pos, side);
    }
}
