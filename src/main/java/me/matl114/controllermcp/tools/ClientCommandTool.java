package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.chat.ChatLog;
import me.matl114.controllermcp.integration.baritone.BaritoneBridge;
import me.matl114.controllermcp.integration.slimefunhelper.SlimefunHelperBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;

/**
 * client_command: runs a mod's own command and returns the chat output captured while it runs.
 * Providers here: baritone (Baritone's configured prefix, its chat-command entry point) and slimefunhelper
 * (MainCommand with MAIN_PREFIX). Output = chat log entries (ChatHud, so client-side messages too) from the call
 * until waitMillis after dispatch.
 */
public final class ClientCommandTool implements McpTool {
    @Override
    public String name() {
        return "client_command";
    }

    @Override
    public String description() {
        return "Run a mod's or proxy's own command and return the output it produced. 'provider' selects the command "
                + "system (Fabric: baritone, slimefunhelper; ZenithProxy: zenithproxy); 'args' is the command text, "
                + "with or without that provider's prefix (the server reads the configured prefix itself, e.g. a "
                + "Baritone prefix changed from '#' to '/#'). Output captured from the call until 'waitMillis' after "
                + "dispatch (default 1000, max 10000) is returned in time order in 'output' (source chat = chat_history "
                + "messages, log = proxy log lines, result = the command's own result text); it may include unrelated "
                + "messages. 'dispatched' is the text actually submitted, 'handled' whether the provider accepted it "
                + "(null when unknown). Unknown providers fail and list the available ones in the error.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .str("provider", "Command system: baritone, slimefunhelper (Fabric) / zenithproxy (ZenithProxy)")
                .str("args", "Command text, prefix optional (e.g. 'goto 100 64 100' for baritone)")
                .integer("waitMillis", "Keep collecting output this long after dispatch (default 1000, max 10000)")
                .required("provider", "args")
                .build();
    }

    static List<String> providers() {
        List<String> p = new ArrayList<>();
        FabricLoader l = FabricLoader.getInstance();
        if (l.isModLoaded("baritone") || l.isModLoaded("baritone-meteor")) p.add("baritone");
        if (l.isModLoaded("slimefunhelper")) p.add("slimefunhelper");
        return p;
    }

    @Override
    public ToolResult call(Args args) {
        String provider = args.requireString("provider").trim().toLowerCase(java.util.Locale.ROOT);
        String text = args.requireString("args");
        int waitMillis = args.integer("waitMillis", 1000, 0, 10_000);
        List<String> providers = providers();
        if (!providers.contains(provider)) {
            throw new ToolException("Unknown or unavailable provider '" + provider + "' (available: " + providers + ")");
        }
        ChatLog log = ChatLog.get();
        long fromSeq = log.nextSeq();
        JsonObject o = new JsonObject();
        o.addProperty("provider", provider);
        try {
            ClientThread.call(() -> {
                Json.requirePlayer(net.minecraft.client.MinecraftClient.getInstance());
                switch (provider) {
                    case "baritone" -> {
                        BaritoneBridge.Dispatch d = BaritoneBridge.dispatch(text);
                        o.addProperty("dispatched", d.dispatched());
                        o.addProperty("handled", d.handled());
                        o.addProperty("via", d.via());
                        o.addProperty("prefix", d.prefix());
                    }
                    case "slimefunhelper" -> {
                        o.addProperty("dispatched", SlimefunHelperBridge.dispatchCommand(text));
                        o.add("handled", null);
                        o.addProperty("prefix", SlimefunHelperBridge.commandPrefix());
                    }
                    default -> throw new ToolException("unreachable");
                }
                return null;
            });
        } catch (LinkageError e) {
            throw new ToolException("Installed " + provider + " version is not compatible with this integration: " + e);
        }
        if (waitMillis > 0) {
            try {
                Thread.sleep(waitMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        JsonArray out = new JsonArray();
        for (ChatLog.Entry e : log.since(fromSeq, 500)) {
            JsonObject j = new JsonObject();
            j.addProperty("source", "chat");
            j.addProperty("seq", e.seq());
            j.addProperty("timeMillis", e.timeMillis());
            j.addProperty("text", e.text());
            if (e.indicator() != null) j.addProperty("indicator", e.indicator());
            out.add(j);
        }
        o.add("output", out);
        o.addProperty("chatFromSeq", fromSeq);
        JsonArray ps = new JsonArray();
        providers.forEach(ps::add);
        o.add("providers", ps);
        return ToolResult.json(o);
    }
}
