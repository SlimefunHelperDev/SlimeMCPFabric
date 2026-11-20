package me.matl114.controllermcp.control;

import com.google.gson.JsonObject;
import java.util.EnumMap;
import java.util.Map;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.mixin.KeyBindingAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;

/**
 * Virtual input owned by the MCP server. All methods must be called on the client thread.
 *
 * <p>Movement ({@code input} tool) is a complete snapshot: every request replaces the previous one, unset
 * keys are released and a previous timer is cancelled. Holds ({@code action} tool) are a separate channel
 * with at most one active hold (use). While a snapshot or hold is active its key states are
 * re-applied at the start of every client tick, so they win over physical keyboard events.
 */
public final class ControlState {
    public enum Move {
        FORWARD,
        BACK,
        LEFT,
        RIGHT,
        JUMP,
        SNEAK,
        SPRINT
    }

    /** Held mouse actions. Mining is not a hold any more; see {@link MineController}. */
    public enum Hold {
        USE
    }

    private static final ControlState INSTANCE = new ControlState();

    private final EnumMap<Move, Boolean> movement = new EnumMap<>(Move.class);
    private boolean movementActive;
    private long movementExpiresAt;
    private long movementSeq;
    private String movementReleaseReason = "never set";

    private Hold hold;
    private long holdExpiresAt;
    private String holdReleaseReason = "never set";

    public static ControlState get() {
        return INSTANCE;
    }

    // ---------------------------------------------------------------- movement

    public long setMovement(Map<Move, Boolean> state, long durationMillis) {
        MinecraftClient client = MinecraftClient.getInstance();
        releaseMovementKeys(client);
        movement.clear();
        for (Move m : Move.values()) {
            movement.put(m, state.getOrDefault(m, false));
        }
        movementSeq++;
        movementActive = movement.containsValue(true);
        movementExpiresAt = System.currentTimeMillis() + durationMillis;
        if (movementActive) {
            applyMovement(client);
        } else {
            movementReleaseReason = "released by request";
        }
        return movementSeq;
    }

    public void releaseMovement(String reason) {
        if (movementActive) {
            movementActive = false;
            movementReleaseReason = reason;
            releaseMovementKeys(MinecraftClient.getInstance());
        }
    }

    // ---------------------------------------------------------------- holds

    public void startHold(Hold type, long durationMillis) {
        releaseHold("replaced by new action");
        hold = type;
        holdExpiresAt = System.currentTimeMillis() + durationMillis;
        applyHold(MinecraftClient.getInstance());
    }

    public void releaseHold(String reason) {
        if (hold != null) {
            MinecraftClient client = MinecraftClient.getInstance();
            setRaw(key(client.options, hold), false);
            if (hold == Hold.USE && client.interactionManager != null && client.player != null
                    && client.player.isUsingItem()) {
                client.interactionManager.stopUsingItem(client.player);
            }
            hold = null;
            holdReleaseReason = reason;
        }
    }

    public Hold activeHold() {
        return hold;
    }

    public void releaseAll(String reason) {
        releaseMovement(reason);
        releaseHold(reason);
        if (MineController.get().isActive()) MineController.get().abort(reason);
    }

    // ---------------------------------------------------------------- tick

    public void onStartTick(MinecraftClient client) {
        MineController.get().onStartTick(client);
        if (!movementActive && hold == null) return;
        if (client.player == null || client.world == null) {
            releaseAll("world/player unloaded");
            return;
        }
        long now = System.currentTimeMillis();
        if (movementActive && now >= movementExpiresAt) {
            releaseMovement("duration elapsed");
        }
        if (hold != null && now >= holdExpiresAt) {
            releaseHold("duration elapsed");
        }
        if (client.currentScreen != null) {
            if (movementActive && ControllerMcpClient.config().releaseInputOnScreenOpen) {
                releaseMovement("screen opened: " + client.currentScreen.getClass().getSimpleName());
            }
            if (hold != null) {
                releaseHold("screen opened: " + client.currentScreen.getClass().getSimpleName());
            }
        }
        if (movementActive) applyMovement(client);
        if (hold != null) applyHold(client);
    }

    private void applyMovement(MinecraftClient client) {
        for (Map.Entry<Move, Boolean> e : movement.entrySet()) {
            setRaw(key(client.options, e.getKey()), e.getValue());
        }
    }

    private void applyHold(MinecraftClient client) {
        setRaw(key(client.options, hold), true);
    }

    private static void releaseMovementKeys(MinecraftClient client) {
        for (Move m : Move.values()) {
            setRaw(key(client.options, m), false);
        }
    }

    /** Writes the pressed flag directly, bypassing StickyKeyBinding toggle semantics. */
    private static void setRaw(KeyBinding binding, boolean pressed) {
        ((KeyBindingAccessor) binding).controllermcp$setPressedRaw(pressed);
    }

    private static KeyBinding key(GameOptions o, Move m) {
        return switch (m) {
            case FORWARD -> o.forwardKey;
            case BACK -> o.backKey;
            case LEFT -> o.leftKey;
            case RIGHT -> o.rightKey;
            case JUMP -> o.jumpKey;
            case SNEAK -> o.sneakKey;
            case SPRINT -> o.sprintKey;
        };
    }

    private static KeyBinding key(GameOptions o, Hold h) {
        return o.useKey;
    }

    // ---------------------------------------------------------------- status

    public JsonObject movementJson() {
        JsonObject o = new JsonObject();
        o.addProperty("active", movementActive);
        JsonObject keys = new JsonObject();
        for (Move m : Move.values()) {
            keys.addProperty(m.name().toLowerCase(), movementActive && movement.getOrDefault(m, false));
        }
        o.add("keys", keys);
        o.addProperty("requestSeq", movementSeq);
        if (movementActive) {
            o.addProperty("remainingMillis", Math.max(0, movementExpiresAt - System.currentTimeMillis()));
        } else {
            o.addProperty("lastReleaseReason", movementReleaseReason);
        }
        return o;
    }

    public JsonObject holdJson() {
        JsonObject o = new JsonObject();
        o.addProperty("active", hold != null);
        if (hold != null) {
            o.addProperty("type", "holdUse");
            o.addProperty("remainingMillis", Math.max(0, holdExpiresAt - System.currentTimeMillis()));
        } else {
            o.addProperty("lastReleaseReason", holdReleaseReason);
        }
        return o;
    }
}
