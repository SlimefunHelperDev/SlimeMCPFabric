package me.matl114.controllermcp.control;

import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mixin.ClientPlayerInteractionManagerAccessor;
import me.matl114.controllermcp.tools.Json;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/**
 * Block mining expressed in the vanilla dig protocol ({@code PlayerActionC2SPacket}). Client thread only.
 *
 * <ul>
 *   <li>{@code start}: sends one START_DESTROY_BLOCK (sequenced) and remembers the position. Nothing is
 *       sent per tick; the client's own breaking state is not touched.</li>
 *   <li>{@code stop}: sends STOP_DESTROY_BLOCK (sequenced) for the current session's position. Whether the
 *       block breaks is decided by the server (enough elapsed time / instant-break).</li>
 *   <li>{@code auto}: vanilla mining: {@code attackBlock} once, then {@code updateBlockBreakingProgress}
 *       every tick (progress, sounds, crack overlay, STOP on completion) until the block breaks, the
 *       session is stopped/aborted, a screen opens, or the time limit is reached.</li>
 *   <li>{@code abort}: ends the current session with ABORT_DESTROY_BLOCK, same as looking away.</li>
 * </ul>
 */
public final class MineController {
    public enum Mode {
        MANUAL,
        AUTO
    }

    private static final MineController INSTANCE = new MineController();

    private Mode mode;
    private BlockPos pos;
    private Direction side;
    private long startedAtMillis;
    private long deadlineMillis;
    private int elapsedTicks;
    private CompletableFuture<JsonObject> autoDone;
    private JsonObject lastResult;

    public static MineController get() {
        return INSTANCE;
    }

    public boolean isAutoActive() {
        return mode == Mode.AUTO;
    }

    public boolean isActive() {
        return mode != null;
    }

    // ---------------------------------------------------------------- primitives

    public JsonObject start(BlockPos target, Direction face, boolean swing) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerInteractionManager im = requireManager(client);
        JsonObject o = new JsonObject();
        if (mode == Mode.AUTO) {
            o.add("replaced", abort("replaced by mine start"));
        } else if (mode == Mode.MANUAL) {
            o.add("previousPos", Json.pos(pos));
            o.addProperty("previousNote", "previous manual session was not aborted (no packet sent for it)");
        }
        ((ClientPlayerInteractionManagerAccessor) im).controllermcp$syncSelectedSlot();
        BlockState state = client.world.getBlockState(target);
        ((ClientPlayerInteractionManagerAccessor) im).controllermcp$sendSequencedPacket(client.world, seq ->
                new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, target, face, seq));
        if (swing) client.player.swingHand(Hand.MAIN_HAND);
        begin(Mode.MANUAL, target, face, Long.MAX_VALUE);
        o.addProperty("sent", "START_DESTROY_BLOCK");
        o.add("pos", Json.pos(target));
        o.addProperty("side", face.asString());
        o.add("block", Json.blockState(state));
        o.add("estimate", estimate(client, target, state));
        return o;
    }

    public JsonObject stop() {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerInteractionManager im = requireManager(client);
        if (mode == null) throw new ToolException("No mining session; use mine start or mine auto first");
        BlockPos target = pos;
        Direction face = side;
        JsonObject o = sessionJson(client);
        Mode was = mode;
        ((ClientPlayerInteractionManagerAccessor) im).controllermcp$syncSelectedSlot();
        ((ClientPlayerInteractionManagerAccessor) im).controllermcp$sendSequencedPacket(client.world, seq ->
                new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, target, face, seq));
        if (was == Mode.AUTO) {
            // Drop the client's own breaking state silently (no ABORT: STOP was the last word).
            ClientPlayerInteractionManagerAccessor acc = (ClientPlayerInteractionManagerAccessor) im;
            acc.controllermcp$setBreakingBlock(false);
            acc.controllermcp$setProgress(0f);
            client.world.setBlockBreakingInfo(client.player.getId(), target, -1);
        }
        o.addProperty("sent", "STOP_DESTROY_BLOCK");
        o.addProperty("note", "The server decides whether the block breaks; query world mode=block after a few ticks");
        finish("stopped", o);
        return o;
    }

    /** Aborts the active session (or vanilla's own breaking if no session). Returns a result object. */
    public JsonObject abort(String reason) {
        MinecraftClient client = MinecraftClient.getInstance();
        JsonObject o = new JsonObject();
        ClientPlayerInteractionManager im = client.interactionManager;
        if (mode == null) {
            if (im != null && im.isBreakingBlock()) {
                o.add("pos", Json.pos(((ClientPlayerInteractionManagerAccessor) im).controllermcp$getBreakingPos()));
                im.cancelBlockBreaking();
                o.addProperty("sent", "ABORT_DESTROY_BLOCK");
                o.addProperty("note", "aborted vanilla (non-MCP) block breaking");
            } else {
                o.addProperty("sent", (String) null);
                o.addProperty("note", "no mining in progress");
            }
            return o;
        }
        o = sessionJson(client);
        if (im != null && client.world != null && client.player != null) {
            if (mode == Mode.AUTO && im.isBreakingBlock()) {
                im.cancelBlockBreaking(); // sends ABORT for the current breaking position and resets state
            } else {
                client.getNetworkHandler().sendPacket(
                        new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.ABORT_DESTROY_BLOCK, pos, side));
            }
            o.addProperty("sent", "ABORT_DESTROY_BLOCK");
        } else {
            o.addProperty("sent", (String) null);
        }
        o.addProperty("reason", reason);
        finish("aborted", o);
        return o;
    }

    /** Starts vanilla mining; the returned future completes when the session ends. */
    public CompletableFuture<JsonObject> auto(BlockPos target, Direction face, long durationMillis) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerInteractionManager im = requireManager(client);
        BlockState state = client.world.getBlockState(target);
        if (state.isAir()) throw new ToolException("Target block is air");
        if (mode != null) abort("replaced by mine auto");
        JsonObject est = estimate(client, target, state);
        if (!im.attackBlock(target, face)) {
            throw new ToolException("attackBlock refused (block breaking restricted for this game mode, or outside "
                    + "the world border)");
        }
        client.player.swingHand(Hand.MAIN_HAND);
        begin(Mode.AUTO, target, face, System.currentTimeMillis() + durationMillis);
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        autoDone = future;
        lastResult = null;
        if (client.world.getBlockState(target).isAir()) {
            JsonObject o = sessionJson(client);
            o.add("estimate", est);
            finish("broken", o); // instant break (creative / instamine)
        }
        return future;
    }

    // ---------------------------------------------------------------- tick

    public void onStartTick(MinecraftClient client) {
        if (mode == null) return;
        ClientWorld world = client.world;
        ClientPlayerEntity player = client.player;
        if (world == null || player == null || client.interactionManager == null) {
            JsonObject o = new JsonObject();
            o.addProperty("reason", "world/player unloaded");
            finish("aborted", o);
            return;
        }
        elapsedTicks++;
        if (mode != Mode.AUTO) return;
        if (client.currentScreen != null) {
            abort("screen opened: " + client.currentScreen.getClass().getSimpleName());
            return;
        }
        if (System.currentTimeMillis() >= deadlineMillis) {
            abort("duration elapsed");
            return;
        }
        if (world.getBlockState(pos).isAir()) {
            finish("broken", sessionJson(client));
            return;
        }
        ClientPlayerInteractionManager im = client.interactionManager;
        if (im.updateBlockBreakingProgress(pos, side)) {
            world.spawnBlockBreakingParticle(pos, side);
            player.swingHand(Hand.MAIN_HAND);
        }
        if (world.getBlockState(pos).isAir()) {
            JsonObject o = sessionJson(client);
            o.addProperty("note", "Broken on the client (predicted); the server confirms or reverts it");
            finish("broken", o);
        }
    }

    // ---------------------------------------------------------------- state

    private void begin(Mode m, BlockPos p, Direction s, long deadline) {
        mode = m;
        pos = p.toImmutable();
        side = s;
        startedAtMillis = System.currentTimeMillis();
        deadlineMillis = deadline;
        elapsedTicks = 0;
    }

    private void finish(String outcome, JsonObject o) {
        o.addProperty("outcome", outcome);
        lastResult = o;
        mode = null;
        CompletableFuture<JsonObject> f = autoDone;
        autoDone = null;
        if (f != null) f.complete(o);
    }

    private JsonObject sessionJson(MinecraftClient client) {
        JsonObject o = new JsonObject();
        o.addProperty("mode", mode == null ? null : mode.name().toLowerCase());
        if (pos != null) {
            o.add("pos", Json.pos(pos));
            o.addProperty("side", side.asString());
            if (client.world != null) o.add("block", Json.blockState(client.world.getBlockState(pos)));
        }
        o.addProperty("elapsedTicks", elapsedTicks);
        o.addProperty("elapsedMillis", System.currentTimeMillis() - startedAtMillis);
        if (mode == Mode.AUTO && client.interactionManager != null) {
            o.addProperty("clientProgress",
                    ((ClientPlayerInteractionManagerAccessor) client.interactionManager).controllermcp$getProgress());
        }
        return o;
    }

    public JsonObject statusJson() {
        MinecraftClient client = MinecraftClient.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("active", mode != null);
        if (mode != null) {
            o.add("session", sessionJson(client));
            if (mode == Mode.AUTO) o.addProperty("remainingMillis", Math.max(0, deadlineMillis - System.currentTimeMillis()));
        }
        if (lastResult != null) o.add("lastResult", lastResult);
        return o;
    }

    private static JsonObject estimate(MinecraftClient client, BlockPos target, BlockState state) {
        JsonObject o = new JsonObject();
        float delta = state.calcBlockBreakingDelta(client.player, client.world, target);
        o.addProperty("progressPerTick", delta);
        o.addProperty("ticksToBreak", delta <= 0 ? -1 : (int) Math.ceil(1.0 / delta));
        o.addProperty("instant", delta >= 1.0f || client.player.getAbilities().creativeMode);
        return o;
    }

    private static ClientPlayerInteractionManager requireManager(MinecraftClient client) {
        if (client.player == null || client.world == null || client.interactionManager == null
                || client.getNetworkHandler() == null) {
            throw new ToolException("Not in a world");
        }
        return client.interactionManager;
    }
}
