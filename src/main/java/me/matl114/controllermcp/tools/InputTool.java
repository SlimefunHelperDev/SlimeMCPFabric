package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import java.util.EnumMap;
import java.util.Locale;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;

public final class InputTool implements McpTool {
    @Override
    public String name() {
        return "input";
    }

    @Override
    public String description() {
        return "Set the complete held movement state: forward(W), back(S), left(A), right(D), jump, sneak, sprint. "
                + "Every call REPLACES the previous state: keys not set to true are released and any previous "
                + "timer is cancelled. Call with no keys (or all false) to release everything. 'durationMillis' "
                + "auto-releases after that time; without it the state is held until the next call, capped at the "
                + "configured maxHoldMillis. Input is also released when the world unloads and (by default) when a "
                + "GUI screen opens. Returns the applied state and the player pose.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .bool("forward", "W").bool("back", "S").bool("left", "A").bool("right", "D")
                .bool("jump", "Space").bool("sneak", "Shift").bool("sprint", "Ctrl")
                .integer("durationMillis", "Auto-release after this many ms (optional)")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        long max = ControllerMcpClient.config().maxHoldMillis;
        long duration = args.lng("durationMillis", max);
        if (duration <= 0) throw new ToolException("'durationMillis' must be positive");
        boolean capped = duration > max;
        long effective = Math.min(duration, max);
        EnumMap<ControlState.Move, Boolean> state = new EnumMap<>(ControlState.Move.class);
        for (ControlState.Move m : ControlState.Move.values()) {
            state.put(m, args.bool(m.name().toLowerCase(Locale.ROOT), false));
        }
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            boolean any = state.containsValue(true);
            if (any && (client.player == null || client.world == null)) {
                throw new ToolException("Not in a world; movement input cannot be applied");
            }
            if (any && client.currentScreen != null && ControllerMcpClient.config().releaseInputOnScreenOpen) {
                throw new ToolException("A screen is open (" + client.currentScreen.getClass().getSimpleName()
                        + "); close it with gui action=close before sending movement input");
            }
            ControlState.get().setMovement(state, effective);
            JsonObject o = new JsonObject();
            o.add("input", ControlState.get().movementJson());
            if (capped) o.addProperty("note", "durationMillis capped to maxHoldMillis=" + max);
            if (client.player != null) o.add("pose", PlayerTool.pose(client.player));
            return o;
        }));
    }
}
