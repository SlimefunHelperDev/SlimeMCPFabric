package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.chat.ChatLog;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.mixin.ChatHudAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ChatHudLine;

public final class ChatHistoryTool implements McpTool {
    @Override
    public String name() {
        return "chat_history";
    }

    @Override
    public String description() {
        return "Read received chat/system messages in order (oldest first). source=log (default): the mod's "
                + "log of every message added to the ChatHud since the client started, each with a sequence "
                + "number; use 'sinceSeq' as a cursor (nextSeq of the response continues it) or 'limit' for the "
                + "latest N. The log keeps chatLogCapacity entries (older ones are dropped and counted). "
                + "source=hud: vanilla ChatHud's own buffer (max 100 lines, cleared by /clear or leaving the world). "
                + "Messages hidden by the server or other mods before reaching the ChatHud are not visible.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("source", "log (default) or hud", "log", "hud")
                .integer("sinceSeq", "log: return messages with seq >= sinceSeq (oldest first)")
                .integer("limit", "Max messages (default 50, max 1000)")
                .bool("includeComponents", "log: include JSON text components (default false)")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String source = args.mode("source", "log", "log", "hud");
        int limit = args.integer("limit", 50, 1, 1000);
        JsonObject o = new JsonObject();
        o.addProperty("source", source);
        if (source.equals("hud")) {
            JsonArray arr = ClientThread.call(() -> {
                List<ChatHudLine> lines = ((ChatHudAccessor) MinecraftClient.getInstance().inGameHud.getChatHud())
                        .controllermcp$getMessages();
                JsonArray a = new JsonArray();
                // vanilla stores newest first; return oldest first
                int n = Math.min(limit, lines.size());
                for (int i = n - 1; i >= 0; i--) {
                    ChatHudLine line = lines.get(i);
                    JsonObject j = new JsonObject();
                    j.addProperty("creationTick", line.creationTick());
                    j.addProperty("text", line.content().getString());
                    if (line.indicator() != null && line.indicator().loggedName() != null) {
                        j.addProperty("indicator", line.indicator().loggedName());
                    }
                    a.add(j);
                }
                return a;
            });
            o.add("messages", arr);
            o.addProperty("returned", arr.size());
            return ToolResult.json(o);
        }
        ChatLog log = ChatLog.get();
        boolean components = args.bool("includeComponents", false);
        List<ChatLog.Entry> entries = args.has("sinceSeq")
                ? log.since(args.lng("sinceSeq", 0), limit)
                : log.latest(limit);
        JsonArray arr = new JsonArray();
        for (ChatLog.Entry e : entries) arr.add(e.toJson(components));
        o.add("messages", arr);
        o.addProperty("returned", arr.size());
        o.addProperty("nextSeq", entries.isEmpty()
                ? (args.has("sinceSeq") ? Math.max(args.lng("sinceSeq", 0), log.oldestSeq()) : log.nextSeq())
                : entries.get(entries.size() - 1).seq() + 1);
        o.addProperty("oldestAvailableSeq", log.oldestSeq());
        o.addProperty("latestSeq", log.nextSeq() - 1);
        o.addProperty("droppedByCapacity", log.droppedCount());
        if (args.has("sinceSeq") && args.lng("sinceSeq", 0) < log.oldestSeq() && log.droppedCount() > 0) {
            o.addProperty("warning", "Messages before seq " + log.oldestSeq() + " were dropped by chatLogCapacity");
        }
        return ToolResult.json(o);
    }
}
