package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.chat.ChatLog;
import me.matl114.controllermcp.integration.jsmacros.JsMacrosBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;

public final class JsMacrosTool implements McpTool {
    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "jsmacros";
    }

    @Override
    public String description() {
        return "JsMacros integration (Fabric only; JsMacros CE 'jsmacrosce' or original JsMacros 'jsmacros'; returns "
                + "available=false when neither is installed). action=status: flavor, macro folder, language extensions, running scripts. action=list: macro files. action=run: run a "
                + "macro 'file' (relative to the macro folder) or inline 'code' in 'language' (default 'js'; inline "
                + "code requires enableJsMacrosInlineCode=true). Scripts use the JsMacros API (Chat, Player, World, "
                + "...) and run on JsMacros threads. With waitMillis > 0 (default 10000) the call waits for the "
                + "script to end and returns ok/error; 'chat' contains chat lines logged meanwhile (Chat.log output "
                + "lands there). action=contexts: running scripts; action=stop: close one ('index') or all.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "status", "list", "run", "contexts", "stop")
                .str("file", "run: macro file relative to the macro folder")
                .str("code", "run: inline script source")
                .str("language", "run: language/file extension for inline code (default js)")
                .integer("waitMillis", "run: wait for the script to finish (default 10000, 0 = don't wait)")
                .integer("index", "stop: context index from action=contexts (default: all)")
                .integer("limit", "list: max files (default 200)")
                .required("action")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "status", "list", "run", "contexts", "stop");
        JsMacrosBridge bridge;
        try {
            bridge = JsMacrosBridge.get();
        } catch (LinkageError e) {
            throw new ToolException("Installed JsMacros version is not compatible with this integration: " + e);
        }
        if (bridge == null) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", "JsMacros is not installed (mod id 'jsmacrosce' or 'jsmacros')");
            return ToolResult.json(o);
        }
        try {
            return switch (action) {
                case "status" -> ToolResult.json(ClientThread.call(bridge::status));
                case "list" -> {
                    int limit = args.integer("limit", 200, 1, 5000);
                    JsonObject o = new JsonObject();
                    JsonArray files = ClientThread.call(() -> bridge.listFiles(limit));
                    o.addProperty("macroFolder", ClientThread.call(() -> bridge.macroFolder().toString()));
                    o.addProperty("count", files.size());
                    o.add("files", files);
                    yield ToolResult.json(o);
                }
                case "contexts" -> {
                    JsonObject o = new JsonObject();
                    o.add("running", ClientThread.call(bridge::contexts));
                    yield ToolResult.json(o);
                }
                case "stop" -> {
                    Integer index = args.has("index") ? args.requireInt("index") : null;
                    JsonObject o = new JsonObject();
                    o.addProperty("closed", ClientThread.call(() -> bridge.stop(index)));
                    yield ToolResult.json(o);
                }
                default -> run(bridge, args);
            };
        } catch (LinkageError e) {
            throw new ToolException("Installed JsMacros version is not compatible with this integration: " + e);
        }
    }

    private static ToolResult run(JsMacrosBridge bridge, Args args) {
        boolean hasFile = args.has("file");
        boolean hasCode = args.has("code");
        if (hasFile == hasCode) throw new ToolException("Provide exactly one of 'file' or 'code'");
        if (hasCode && !ControllerMcpClient.config().enableJsMacrosInlineCode) {
            throw new ToolException("Inline JsMacros code is disabled. Set \"enableJsMacrosInlineCode\": true in "
                    + "config/controller-mcp.json (running macro files is always allowed)");
        }
        int waitMillis = args.integer("waitMillis", 10_000, 0, 600_000);
        long fromSeq = ChatLog.get().nextSeq();
        long start = System.currentTimeMillis();
        CompletableFuture<JsonObject> done = ClientThread.call(() -> hasFile
                ? bridge.runFile(args.requireString("file"))
                : bridge.runCode(args.string("language", "js"), args.requireString("code")));
        JsonObject o = new JsonObject();
        o.addProperty("started", true);
        if (waitMillis > 0) {
            try {
                JsonObject r = done.get(waitMillis, TimeUnit.MILLISECONDS);
                o.addProperty("finished", true);
                r.entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
            } catch (TimeoutException e) {
                o.addProperty("finished", false);
                o.addProperty("note", "Still running after waitMillis; see action=contexts / stop");
            } catch (Exception e) {
                throw new ToolException("Waiting for the script failed: " + e);
            }
        } else {
            o.addProperty("finished", done.isDone());
        }
        o.addProperty("elapsedMillis", System.currentTimeMillis() - start);
        if (done.isDone()) {
            // JsMacros posts Chat.log etc. to the render thread; let those queued tasks run before collecting chat.
            for (int i = 0; i < 2; i++) ClientThread.call(() -> null);
        }
        JsonArray chat = new JsonArray();
        for (ChatLog.Entry e : ChatLog.get().since(fromSeq, 200)) chat.add(e.toJson(false));
        o.add("chat", chat);
        boolean failed = o.has("ok") && !o.get("ok").getAsBoolean();
        if (failed) {
            ToolResult r = ToolResult.error("JsMacros script failed: " + o.get("error").getAsString());
            r.addText(ToolResult.pretty(o));
            return r;
        }
        return ToolResult.json(o);
    }
}
