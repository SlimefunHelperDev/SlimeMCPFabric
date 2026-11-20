package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.chat.ChatLog;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.integration.baritone.BaritoneBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;

public final class BaritoneTool implements McpTool {
    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "baritone";
    }

    @Override
    public String description() {
        return "Baritone pathfinding (Fabric only; returns available=false when not installed). action=status: "
                + "pathing, goal, ETA, active process, inGoal. action=goto: path to x,y,z (block), x,z (column) or "
                + "y (level). action=mine: mine 'blocks' (ids) up to 'quantity' (0 = unlimited). action=command: run "
                + "a Baritone command such as 'follow player Steve' or 'farm' (leading '#' optional); Baritone's "
                + "chat feedback is returned in 'chat'. action=cancel: stop everything. Starting goto/mine/command "
                + "releases this server's input, holdUse and mine session first (Baritone then owns movement). "
                + "waitMillis > 0 waits until Baritone stops pathing or the time elapses.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "status", "goto", "mine", "command", "cancel")
                .integer("x", "goto: X").integer("y", "goto: Y").integer("z", "goto: Z")
                .strArray("blocks", "mine: block ids, e.g. ['diamond_ore','deepslate_diamond_ore']")
                .integer("quantity", "mine: how many to mine (default 0 = until cancelled)")
                .str("text", "command: Baritone command line")
                .integer("waitMillis", "goto/mine/command: wait until pathing stops (default 0)")
                .required("action")
                .build();
    }

    static boolean installed() {
        FabricLoader l = FabricLoader.getInstance();
        return l.isModLoaded("baritone") || l.isModLoaded("baritone-meteor");
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "status", "goto", "mine", "command", "cancel");
        if (!installed()) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", "Baritone (mod id 'baritone' or 'baritone-meteor') is not installed");
            return ToolResult.json(o);
        }
        try {
            if (action.equals("status")) return ToolResult.json(ClientThread.call(BaritoneBridge::status));
            long fromSeq = ChatLog.get().nextSeq();
            JsonObject o = ClientThread.call(() -> {
                Json.requirePlayer(net.minecraft.client.MinecraftClient.getInstance());
                JsonObject r = new JsonObject();
                r.addProperty("action", action);
                if (!action.equals("cancel")) ControlState.get().releaseAll("baritone " + action);
                switch (action) {
                    case "goto" -> r.addProperty("goal", BaritoneBridge.goTo(
                            args.has("x") ? args.requireInt("x") : null,
                            args.has("y") ? args.requireInt("y") : null,
                            args.has("z") ? args.requireInt("z") : null));
                    case "mine" -> {
                        List<String> blocks = args.strings("blocks");
                        if (blocks.isEmpty()) throw new ToolException("mine needs 'blocks'");
                        int quantity = args.integer("quantity", 0, 0, 1_000_000);
                        BaritoneBridge.mine(quantity, blocks.toArray(String[]::new));
                        r.addProperty("quantity", quantity);
                    }
                    case "command" -> r.addProperty("accepted", BaritoneBridge.command(args.requireString("text")));
                    case "cancel" -> r.addProperty("cancelled", BaritoneBridge.cancel());
                    default -> throw new ToolException("unreachable");
                }
                return r;
            });
            int waitMillis = args.integer("waitMillis", 0, 0, 600_000);
            if (waitMillis > 0 && !action.equals("cancel")) {
                long deadline = System.currentTimeMillis() + waitMillis;
                sleep(500); // give Baritone a tick or two to start pathing
                while (System.currentTimeMillis() < deadline && ClientThread.call(BaritoneBridge::isPathing)) {
                    sleep(250);
                }
                o.addProperty("stillPathing", ClientThread.call(BaritoneBridge::isPathing));
            }
            if (action.equals("goto")) o.addProperty("inGoal", ClientThread.call(BaritoneBridge::inGoal));
            o.add("status", ClientThread.call(BaritoneBridge::status));
            JsonArray chat = new JsonArray();
            for (ChatLog.Entry e : ChatLog.get().since(fromSeq, 100)) chat.add(e.toJson(false));
            o.add("chat", chat);
            return ToolResult.json(o);
        } catch (LinkageError e) {
            throw new ToolException("Installed Baritone version is not compatible with this integration: " + e);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("Interrupted");
        }
    }
}
