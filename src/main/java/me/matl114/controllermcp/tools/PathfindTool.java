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

public final class PathfindTool implements McpTool {
    @Override
    public Tier tier() {
        return Tier.CORE;
    }

    @Override
    public String name() {
        return "pathfind";
    }

    @Override
    public String description() {
        return "Pathfinding through the implementation's pathfinder ('provider': Baritone on Fabric, ZenithProxy's "
                + "built-in pathfinder on ZenithProxy; available=false when there is none). action=status: pathing, "
                + "goal, active process, inGoal (and ETA when known). action=goto: path to x,y,z (block), x,z "
                + "(column) or y (level). action=mine: find and mine 'blocks' (ids) up to 'quantity' (0 = unlimited; "
                + "providers without quantity support accept only 0). action=cancel: stop. Starting goto/mine "
                + "releases this server's input, holdUse and mine session first (the pathfinder then owns movement). "
                + "waitMillis > 0 waits until pathing stops or the time elapses. Other pathfinder commands: "
                + "client_command.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation (default status)", "status", "goto", "mine", "cancel")
                .integer("x", "goto: X").integer("y", "goto: Y").integer("z", "goto: Z")
                .strArray("blocks", "mine: block ids, e.g. ['diamond_ore','deepslate_diamond_ore']")
                .integer("quantity", "mine: how many to mine (default 0 = until cancelled)")
                .integer("waitMillis", "goto/mine: wait until pathing stops (default 0)")
                .build();
    }

    static boolean installed() {
        FabricLoader l = FabricLoader.getInstance();
        return l.isModLoaded("baritone") || l.isModLoaded("baritone-meteor");
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", "status", "status", "goto", "mine", "cancel");
        if (!installed()) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.add("provider", null);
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
                r.addProperty("provider", "baritone");
                if (!action.equals("cancel")) ControlState.get().releaseAll("pathfind " + action);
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
                boolean still = ClientThread.call(BaritoneBridge::isPathing);
                o.addProperty("finished", !still);
                o.addProperty("stillPathing", still);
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
