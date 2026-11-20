package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.chat.ChatLog;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

public final class ChatTool implements McpTool {
    @Override
    public String name() {
        return "chat";
    }

    @Override
    public String description() {
        return "Send a chat message or a command. Text starting with '/' is sent as a command (without the "
                + "slash), anything else as a chat message. 'sent=true' only means the packet was handed to the "
                + "network; the server's reaction is reported separately in 'feedback': chat messages received "
                + "within 'waitMillis' after sending (default 500, max 10000). Use chat_history with "
                + "'sinceSeq'=feedbackFromSeq for later messages.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .str("text", "Message or '/command ...'")
                .integer("waitMillis", "How long to collect feedback messages (default 500, 0 = none)")
                .required("text")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String text = args.requireString("text");
        if (text.isBlank()) throw new ToolException("'text' is empty");
        if (text.length() > 32_000) throw new ToolException("'text' is too long");
        int waitMillis = args.integer("waitMillis", 500, 0, 10_000);
        boolean command = text.startsWith("/");
        long fromSeq = ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            ClientPlayNetworkHandler nh = client.getNetworkHandler();
            if (nh == null || client.player == null) throw new ToolException("Not connected to a world/server");
            long seq = ChatLog.get().nextSeq();
            if (command) {
                nh.sendChatCommand(text.substring(1));
            } else {
                nh.sendChatMessage(text);
            }
            client.inGameHud.getChatHud().addToMessageHistory(text);
            return seq;
        });
        if (waitMillis > 0) {
            try {
                Thread.sleep(waitMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        List<ChatLog.Entry> feedback = ChatLog.get().since(fromSeq, 200);
        JsonObject o = new JsonObject();
        o.addProperty("sent", true);
        o.addProperty("kind", command ? "command" : "chat");
        o.addProperty("text", text);
        o.addProperty("feedbackFromSeq", fromSeq);
        o.addProperty("waitedMillis", waitMillis);
        JsonArray arr = new JsonArray();
        for (ChatLog.Entry e : feedback) arr.add(e.toJson(false));
        o.add("feedback", arr);
        o.addProperty("note", "Feedback is every chat line received after sending; it may include unrelated "
                + "messages, and an empty list does not prove the server ignored the input.");
        return ToolResult.json(o);
    }
}
