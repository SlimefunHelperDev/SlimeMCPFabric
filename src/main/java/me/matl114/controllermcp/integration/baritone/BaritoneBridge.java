package me.matl114.controllermcp.integration.baritone;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.behavior.IPathingBehavior;
import baritone.api.event.events.ChatEvent;
import baritone.api.event.events.TabCompleteEvent;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.pathing.goals.GoalYLevel;
import baritone.api.process.IBaritoneProcess;
import com.google.gson.JsonObject;
import java.util.Optional;
import me.matl114.controllermcp.mcp.ToolException;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;

/** The only class touching Baritone API types; loaded only when a Baritone build is installed. Client thread. */
public final class BaritoneBridge {
    private BaritoneBridge() {}

    private static IBaritone baritone() {
        IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (b == null) throw new ToolException("Baritone has no primary instance");
        return b;
    }

    public static JsonObject status() {
        MinecraftClient client = MinecraftClient.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("available", true);
        o.addProperty("provider", "baritone");
        IBaritone b = baritone();
        IPathingBehavior pathing = b.getPathingBehavior();
        o.addProperty("pathing", pathing.isPathing());
        Goal goal = pathing.getGoal();
        o.addProperty("goal", goal == null ? null : goal.toString());
        Optional<Double> eta = pathing.estimatedTicksToGoal();
        o.addProperty("estimatedTicksToGoal", eta.orElse(null));
        Optional<IBaritoneProcess> proc = b.getPathingControlManager().mostRecentInControl();
        o.addProperty("process", proc.map(IBaritoneProcess::displayName).orElse(null));
        if (client.player != null && goal != null) {
            o.addProperty("inGoal", goal.isInGoal(client.player.getBlockPos()));
        }
        return o;
    }

    public static boolean isPathing() {
        return baritone().getPathingBehavior().isPathing();
    }

    /** Whether the player stands in the current/most recent custom goal. */
    public static Boolean inGoal() {
        MinecraftClient client = MinecraftClient.getInstance();
        Goal goal = baritone().getCustomGoalProcess().mostRecentGoal();
        if (goal == null || client.player == null) return null;
        return goal.isInGoal(client.player.getBlockPos());
    }

    public static String goTo(Integer x, Integer y, Integer z) {
        Goal goal;
        if (x != null && y != null && z != null) {
            goal = new GoalBlock(new BlockPos(x, y, z));
        } else if (x != null && z != null && y == null) {
            goal = new GoalXZ(x, z);
        } else if (y != null && x == null && z == null) {
            goal = new GoalYLevel(y);
        } else {
            throw new ToolException("goto needs x,y,z (block), x,z (column) or y (level)");
        }
        baritone().getCustomGoalProcess().setGoalAndPath(goal);
        return goal.toString();
    }

    public static void mine(int quantity, String... blocks) {
        baritone().getMineProcess().mineByName(quantity, blocks);
    }

    /** Result of client_command provider=baritone. */
    public record Dispatch(String dispatched, boolean handled, String via, String prefix) {}

    /**
     * Submits a Baritone command the way SlimefunHelper's BaritoneHooks.handleCommand does: with Baritone's current
     * 'prefix' setting (users may change '#' to e.g. '/#'), through Baritone's own chat-command entry point
     * (game event handler onSendChatMessage); handled = the chat event was cancelled. If Baritone did not take it
     * there (e.g. prefixControl disabled), the command manager executes it directly.
     */
    /** Baritone's configured command prefix. */
    public static String prefix() {
        return BaritoneAPI.getSettings().prefix.value;
    }

    /**
     * client_command suggest: Baritone's own chat tab completion. Fires a TabCompleteEvent with the text as typed in
     * chat ("<prefix><command>") through Baritone's game event handler, like ChatEvent for running commands; that is
     * where Baritone completes labels and settings as well as arguments. Falls back to the command manager's
     * tabComplete when Baritone does not take the event. Ranges refer to 'input' (with prefix).
     */
    public static com.google.gson.JsonObject suggest(String args, Integer cursor) {
        String prefix = prefix();
        String body = args.stripLeading();
        if (!prefix.isEmpty() && body.startsWith(prefix)) body = body.substring(prefix.length());
        else if (body.startsWith("/#")) body = body.substring(2);
        else if (body.startsWith("#")) body = body.substring(1);
        String input = prefix + body;
        int c = cursor == null ? input.length() : Math.max(prefix.length(), Math.min(cursor, input.length()));
        String upTo = input.substring(0, c);
        int start = upTo.lastIndexOf(' ') + 1;
        TabCompleteEvent event = new TabCompleteEvent(upTo);
        baritone().getGameEventHandler().onPreTabComplete(event);
        java.util.List<String> completions;
        String via;
        if (event.completions != null) {
            completions = java.util.Arrays.asList(event.completions);
            via = "tab-complete-event";
        } else {
            completions = baritone().getCommandManager().tabComplete(upTo.substring(prefix.length())).toList();
            via = "command-manager";
            start = Math.max(start, prefix.length());
        }
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (String t : completions) {
            com.google.gson.JsonObject j = new com.google.gson.JsonObject();
            j.addProperty("text", t);
            j.addProperty("start", start);
            j.addProperty("end", c);
            j.add("tooltip", null);
            arr.add(j);
        }
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("input", input);
        o.addProperty("cursor", c);
        o.addProperty("via", via);
        o.add("suggestions", arr);
        com.google.gson.JsonObject r = new com.google.gson.JsonObject();
        r.addProperty("start", start);
        r.addProperty("end", c);
        o.add("range", r);
        return o;
    }

    public static Dispatch dispatch(String args) {
        String prefix = BaritoneAPI.getSettings().prefix.value;
        String body = args.strip();
        if (!prefix.isEmpty() && body.startsWith(prefix)) body = body.substring(prefix.length());
        else if (body.startsWith("/#")) body = body.substring(2);
        else if (body.startsWith("#")) body = body.substring(1);
        body = body.strip();
        if (body.isEmpty()) throw new ToolException("Empty Baritone command");
        String line = prefix + body;
        ChatEvent event = new ChatEvent(line);
        baritone().getGameEventHandler().onSendChatMessage(event);
        if (event.isCancelled()) return new Dispatch(line, true, "chat-command", prefix);
        boolean ok = baritone().getCommandManager().execute(body);
        return new Dispatch(body, ok, "command-manager", prefix);
    }

    public static boolean cancel() {
        return baritone().getPathingBehavior().cancelEverything();
    }
}
