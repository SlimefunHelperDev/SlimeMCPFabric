package me.matl114.controllermcp.integration.baritone;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.behavior.IPathingBehavior;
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

    public static boolean command(String text) {
        String t = text.startsWith("#") ? text.substring(1) : text;
        return baritone().getCommandManager().execute(t);
    }

    public static boolean cancel() {
        return baritone().getPathingBehavior().cancelEverything();
    }
}
