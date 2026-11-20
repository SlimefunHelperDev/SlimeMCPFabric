package me.matl114.controllermcp.mcp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Result of an MCP {@code tools/call}. */
public final class ToolResult {
    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private final JsonArray content = new JsonArray();
    private JsonObject structured;
    private boolean error;

    public static ToolResult json(JsonObject data) {
        ToolResult r = new ToolResult();
        r.structured = data;
        r.addText(PRETTY.toJson(data));
        return r;
    }

    public static ToolResult error(String message) {
        ToolResult r = new ToolResult();
        r.error = true;
        r.addText(message);
        return r;
    }

    public ToolResult addText(String text) {
        JsonObject c = new JsonObject();
        c.addProperty("type", "text");
        c.addProperty("text", text);
        content.add(c);
        return this;
    }

    public ToolResult addImage(String base64, String mimeType) {
        JsonObject c = new JsonObject();
        c.addProperty("type", "image");
        c.addProperty("data", base64);
        c.addProperty("mimeType", mimeType);
        content.add(c);
        return this;
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.add("content", content);
        if (structured != null) {
            o.add("structuredContent", structured);
        }
        o.addProperty("isError", error);
        return o;
    }

    public static String pretty(JsonElement e) {
        return PRETTY.toJson(e);
    }
}
