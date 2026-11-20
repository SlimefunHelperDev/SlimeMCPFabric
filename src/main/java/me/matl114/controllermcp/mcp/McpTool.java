package me.matl114.controllermcp.mcp;

import com.google.gson.JsonObject;

/** An MCP tool. {@link #call} runs on an HTTP worker thread; use {@code ClientThread} for game access. */
public interface McpTool {
    /**
     * Implementation tier, published in {@code tools/list} as {@code _meta["controller-mcp/tier"]}.
     * {@code core}: implementable by any Minecraft client, including protocol-level/headless ones.
     * {@code gui}: requires a full (Fabric) client with rendering, Screens or an integrated server.
     */
    enum Tier {
        CORE,
        GUI
    }

    String name();

    String description();

    /** JSON Schema of the {@code arguments} object. */
    JsonObject inputSchema();

    ToolResult call(Args args);

    default Tier tier() {
        return Tier.CORE;
    }
}
