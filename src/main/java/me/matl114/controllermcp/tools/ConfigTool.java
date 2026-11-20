package me.matl114.controllermcp.tools;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.config.ConfigNamespace;
import me.matl114.controllermcp.config.ConfigProtocol;
import me.matl114.controllermcp.integration.slimefunhelper.SlimefunHelperConfigNamespace;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;

/** The slime-mcp config protocol. Namespaces here: {@code slimefunhelper} (when installed). */
public final class ConfigTool implements McpTool {
    @Override
    public String name() {
        return "config";
    }

    @Override
    public String description() {
        return "Config protocol (read / modify / reset configuration by namespace). request=GET_CONFIG, payload "
                + "{\"<ns>\": {}} (all paths of a namespace; nested selector {\"<ns>\": {\"a\": {\"b\": {}}}} for a subtree; "
                + "payload {} = every namespace) -> response CONFIG_CONTENT {\"<ns>\": {nested config}}. "
                + "request=MODIFY_CONFIG, payload {\"<ns>:a.b.c\": value} (typed JSON values) -> CONFIG_MODIFY_CONFIRM "
                + "{\"<ns>:a.b.c\": stored value}; all entries are validated first and nothing changes if any is invalid. "
                + "request=RESET_CONFIG, payload {\"<ns>\": {}} or a nested selector -> CONFIG_CONTENT of the reset "
                + "subtrees (defaults). Changes are persisted. The result lists the available 'namespaces' (depends on "
                + "the implementation, e.g. slimefunhelper on Fabric; zenithproxy, zenithhelper on ZenithProxy). Values of "
                + "fields named like password/token/secret are returned as <redacted> but can be modified.";
    }

    @Override
    public JsonObject inputSchema() {
        JsonObject s = Schema.object()
                .enumStr("request", "Config request", "GET_CONFIG", "MODIFY_CONFIG", "RESET_CONFIG")
                .required("request")
                .build();
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "object");
        payload.addProperty("description", "Request payload as in the config protocol: GET/RESET {\"<ns>\": {selector}}, "
                + "MODIFY {\"<ns>:<a.b.c>\": value} (default {})");
        s.getAsJsonObject("properties").add("payload", payload);
        return s;
    }

    @Override
    public ToolResult call(Args args) {
        String request = args.mode("request", null, "GET_CONFIG", "MODIFY_CONFIG", "RESET_CONFIG");
        JsonElement p = args.raw().get("payload");
        if (p != null && !p.isJsonNull() && !p.isJsonObject()) throw new ToolException("'payload' must be a JSON object");
        JsonObject payload = p == null || p.isJsonNull() ? new JsonObject() : p.getAsJsonObject();
        return ToolResult.json(ClientThread.call(() -> ConfigProtocol.handle(request, payload, namespaces(),
                new ConfigProtocol.Hooks() {
                    @Override
                    public void save() {
                        // SlimefunHelper settings mark their config for saving on every change
                    }

                    @Override
                    public void afterCommit(List<String> namespaces, Map<String, List<String>> paths) {}
                })));
    }

    private static Map<String, ConfigNamespace> namespaces() {
        Map<String, ConfigNamespace> m = new LinkedHashMap<>();
        if (FabricLoader.getInstance().isModLoaded("slimefunhelper")) {
            try {
                m.put("slimefunhelper", new SlimefunHelperConfigNamespace());
            } catch (LinkageError e) {
                throw new ToolException("Installed SlimefunHelper version is not compatible with this integration: " + e);
            }
        }
        return m;
    }
}
