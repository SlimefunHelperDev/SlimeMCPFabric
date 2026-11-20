package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.integration.slimefunhelper.SlimefunHelperBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;

public final class SlimefunHelperTool implements McpTool {
    private static final String MOD_ID = "slimefunhelper";

    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "slimefunhelper";
    }

    @Override
    public String description() {
        return "SlimefunHelper integration (Fabric only; returns available=false when not installed). "
                + "action=list: module groups and modules (name, active, enabled flag, has settings), optional "
                + "'group' filter. action=get: one module's details and editable settings (key, path, type, value). "
                + "action=enable/disable/toggle: change the module's enable flag ('module' = name or 'group/name'). "
                + "Settings are changed through the 'config' tool, namespace slimefunhelper "
                + "(slimefunhelper:<group>.<module>.settings.<setting path>). 'active' may update on the next tick; "
                + "re-read with action=get.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "list", "get", "enable", "disable", "toggle")
                .str("module", "Module name or 'group/name'")
                .str("group", "list: only this group")
                .required("action")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "list", "get", "enable", "disable", "toggle");
        if (!FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", "SlimefunHelper (mod id '" + MOD_ID + "') is not installed");
            return ToolResult.json(o);
        }
        try {
            return ToolResult.json(ClientThread.call(() -> switch (action) {
                case "list" -> SlimefunHelperBridge.list(args.string("group", null));
                case "get" -> SlimefunHelperBridge.get(args.requireString("module"));
                case "enable" -> SlimefunHelperBridge.setEnabled(args.requireString("module"), true);
                case "disable" -> SlimefunHelperBridge.setEnabled(args.requireString("module"), false);
                case "toggle" -> SlimefunHelperBridge.setEnabled(args.requireString("module"), null);
                default -> throw new ToolException("unreachable");
            }));
        } catch (LinkageError e) {
            throw new ToolException("Installed SlimefunHelper version is not compatible with this integration: " + e);
        }
    }
}
