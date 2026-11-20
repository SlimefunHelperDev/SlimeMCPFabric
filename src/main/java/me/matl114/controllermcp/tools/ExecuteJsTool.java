package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.McpConfig;
import me.matl114.controllermcp.integration.jsrunner.JsRunnerBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;

public final class ExecuteJsTool implements McpTool {
    private static final String MOD_ID = "jsrunner";

    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "execute_js";
    }

    @Override
    public String description() {
        return "Run JavaScript in the game process through the JsRunner mod (GraalVM JS driver, as used by "
                + "JsMacros, without JsMacros helpers). Requires the 'jsrunner' mod and enableExecuteJs=true in "
                + "config/controller-mcp.json. Bindings: mc (MinecraftClient) and runtimeNamespace ('named' = Yarn "
                + "names in runClient, 'intermediary' = class_XXXX names in a normal install); use Java.type(...) for "
                + "other classes. print/console.log output is returned in 'output'; the last expression is returned "
                + "as JSON (Java objects as {javaClass,toString}). thread=client (default) evaluates on the game "
                + "thread; thread=worker on an MCP worker thread. 'session' keeps a persistent context (variables "
                + "survive between calls); action=sessions lists them, action=close closes one. The timeout cancels "
                + "the evaluation (a session survives an interrupt).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "run (default), status, sessions, close", "run", "status", "sessions", "close")
                .str("code", "run: script source")
                .str("language", "run: Graal language id (default js)")
                .enumStr("thread", "run: where to evaluate (default client)", "client", "worker")
                .str("session", "run: persistent session name (omit for a fresh context); close: session to close")
                .integer("timeoutMillis", "run: max run time (default 10000, capped by executeJsMaxTimeoutMillis)")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", "run", "run", "status", "sessions", "close");
        if (!FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", "JsRunner (mod id 'jsrunner') is not installed");
            return ToolResult.json(o);
        }
        McpConfig cfg = ControllerMcpClient.config();
        if (!cfg.enableExecuteJs) {
            throw new ToolException("execute_js is disabled. Set \"enableExecuteJs\": true in "
                    + FabricLoader.getInstance().getConfigDir().resolve("controller-mcp.json")
                    + " and restart the client (grants arbitrary code execution to MCP clients).");
        }
        try {
            // Load the engine on this worker thread so the game thread never waits for Graal startup.
            JsonObject info = JsRunnerBridge.ensureLoaded();
            switch (action) {
                case "status" -> {
                    info.addProperty("available", true);
                    info.add("sessions", JsRunnerBridge.sessions());
                    return ToolResult.json(info);
                }
                case "sessions" -> {
                    JsonObject o = new JsonObject();
                    o.add("sessions", JsRunnerBridge.sessions());
                    return ToolResult.json(o);
                }
                case "close" -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("closed", JsRunnerBridge.closeSession(args.requireString("session")));
                    return ToolResult.json(o);
                }
                default -> {
                    return run(args, cfg);
                }
            }
        } catch (LinkageError e) {
            throw new ToolException("Installed JsRunner version is not compatible with this integration: " + e);
        }
    }

    private static ToolResult run(Args args, McpConfig cfg) {
        String code = args.requireString("code");
        String language = args.string("language", "js");
        String session = args.string("session", null);
        boolean client = args.mode("thread", "client", "client", "worker").equals("client");
        long timeout = Math.min(args.lng("timeoutMillis", 10_000), cfg.executeJsMaxTimeoutMillis);
        if (timeout <= 0) throw new ToolException("'timeoutMillis' must be positive");
        JsonObject o;
        if (client) {
            o = ClientThread.call(() -> JsRunnerBridge.eval(language, code, session, timeout), timeout + 5_000);
        } else {
            o = ClientThread.await(CompletableFuture.supplyAsync(() -> JsRunnerBridge.eval(language, code, session, timeout)),
                    timeout + 5_000);
        }
        o.addProperty("thread", client ? "client" : "worker");
        if (!o.get("ok").getAsBoolean()) {
            ToolResult r = ToolResult.error("Script failed: " + o.get("error").getAsString());
            r.addText(ToolResult.pretty(o));
            return r;
        }
        return ToolResult.json(o);
    }
}
