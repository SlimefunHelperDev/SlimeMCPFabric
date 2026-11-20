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
        return "Run a mod's or proxy's own command and return the output it produced, list the providers, or get "
                + "a provider's own tab completion. action=run (default) | list | suggest. "
                + "action=list: available providers with their current command prefix. "
                + "action=suggest: the provider's tab completion of 'args' at 'cursor' (default end): input (args "
                + "normalized to the provider's form), suggestions [{text, start, end, tooltip}] with ranges in input. "
                + "action=run: 'provider' selects the command "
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
                .enumStr("action", "run (default), list or suggest", "run", "list", "suggest")
                .str("provider", "run/suggest: command system: baritone, slimefunhelper (Fabric) / zenithproxy (ZenithProxy)")
                .str("args", "run/suggest: command text, prefix optional (e.g. 'goto 100 64 100' for baritone)")
                .integer("waitMillis", "run: keep collecting output this long after dispatch (default 1000, max 10000)")
                .integer("cursor", "suggest: completion position in the normalized input (default: end)")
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
        String action = args.mode("action", "run", "run", "list", "suggest");
        List<String> providers = providers();
        if (action.equals("list")) return ToolResult.json(ClientThread.call(() -> list(providers)));
        String provider = args.requireString("provider").trim().toLowerCase(java.util.Locale.ROOT);
        String text = args.requireString("args");
        if (!providers.contains(provider)) {
            throw new ToolException("Unknown or unavailable provider '" + provider + "' (available: " + providers + ")");
        }
        if (action.equals("suggest")) return ToolResult.json(suggest(provider, text, args));
        int waitMillis = args.integer("waitMillis", 1000, 0, 10_000);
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

    private static JsonObject list(List<String> providers) {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (String p : providers) {
            JsonObject j = new JsonObject();
            j.addProperty("name", p);
            switch (p) {
                case "baritone" -> {
                    j.addProperty("prefix", BaritoneBridge.prefix());
                    j.addProperty("description", "Baritone commands (submitted through Baritone's chat-command entry with its prefix)");
                }
                case "slimefunhelper" -> {
                    j.addProperty("prefix", SlimefunHelperBridge.commandPrefix());
                    j.addProperty("description", "SlimefunHelper client commands (MainCommand)");
                }
                default -> { }
            }
            arr.add(j);
        }
        o.add("providers", arr);
        return o;
    }

    private static JsonObject suggest(String provider, String text, Args args) {
        Integer cursor = args.has("cursor") ? args.integer("cursor", 0, 0, Integer.MAX_VALUE) : null;
        try {
            JsonObject o;
            if (provider.equals("baritone")) {
                o = ClientThread.call(() -> BaritoneBridge.suggest(text, cursor));
            } else {
                String input = ClientThread.call(() -> SlimefunHelperBridge.normalizedInput(text));
                int c = cursor == null ? input.length() : Math.min(cursor, input.length());
                var future = ClientThread.call(() -> SlimefunHelperBridge.suggest(input, c));
                com.mojang.brigadier.suggestion.Suggestions s = future.get(5, java.util.concurrent.TimeUnit.SECONDS);
                o = new JsonObject();
                o.addProperty("input", input);
                o.addProperty("cursor", c);
                o.add("suggestions", ChatSuggestionTool.toJson(s));
                o.add("range", ChatSuggestionTool.range(s.getRange().getStart(), s.getRange().getEnd()));
            }
            o.addProperty("provider", provider);
            o.addProperty("action", "suggest");
            return o;
        } catch (LinkageError e) {
            throw new ToolException("Installed " + provider + " version is not compatible with this integration: " + e);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new ToolException(provider + " did not complete within 5 s");
        } catch (ToolException e) {
            throw e;
        } catch (Exception e) {
            throw new ToolException(provider + " completion failed: " + e);
        }
    }
}
