package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

/**
 * Server-side tab completion without touching the chat screen, like SlimefunHelper's
 * ClientUtils.getServerCommandTabResult: parse with the client's command tree and getCompletionSuggestions (vanilla
 * asks the server for nodes that need it); the tool waits for that future.
 */
public final class ChatSuggestionTool implements McpTool {
    @Override
    public String name() {
        return "chat_suggestion";
    }

    @Override
    public String description() {
        return "Server-side tab completion of chat/command text, without opening or filling the chat box: the "
                + "completion request is sent and the call returns when its future completes. 'text' starting with '/' "
                + "is a command (Fabric: parsed with the client's command tree and getCompletionSuggestions, vanilla "
                + "asks the server for nodes that need it; ZenithProxy: the vanilla command_suggestion request packet); "
                + "other text completes online player names for the last word. 'cursor' (default end of text), "
                + "'timeoutMillis' (default 2000, max 10000). Returns suggestions [{text, start, end, tooltip}] where "
                + "start/end is the range of 'text' each suggestion replaces.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .str("text", "Chat or '/command' text to complete")
                .integer("cursor", "Completion position in text (default: end)")
                .integer("timeoutMillis", "Wait for the completion (default 2000, max 10000)")
                .required("text")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String text = args.requireString("text");
        int cursor = args.integer("cursor", text.length(), 0, text.length());
        int timeout = args.integer("timeoutMillis", 2000, 1, 10_000);
        boolean command = text.startsWith("/");
        JsonObject o = new JsonObject();
        o.addProperty("text", text);
        o.addProperty("cursor", cursor);
        o.addProperty("command", command);
        if (!command) {
            o.addProperty("source", "players");
            ClientThread.call(() -> {
                ClientPlayNetworkHandler nh = handler();
                int start = text.lastIndexOf(' ', Math.max(0, cursor - 1)) + 1;
                if (start > cursor) start = cursor;
                String word = text.substring(start, cursor).toLowerCase(Locale.ROOT);
                Collection<String> names = nh.getCommandSource().getChatSuggestions();
                List<String> match = new ArrayList<>();
                for (String n : names) if (n.toLowerCase(Locale.ROOT).startsWith(word)) match.add(n);
                match.sort(String.CASE_INSENSITIVE_ORDER);
                JsonArray arr = new JsonArray();
                for (String n : match) arr.add(entry(n, start, cursor, null));
                o.add("suggestions", arr);
                o.add("range", range(start, cursor));
                return null;
            });
            return ToolResult.json(o);
        }
        CompletableFuture<Suggestions> future = ClientThread.call(() -> {
            ClientPlayNetworkHandler nh = handler();
            StringReader reader = new StringReader(text);
            reader.skip(); // '/'
            var dispatcher = nh.getCommandDispatcher();
            var parse = dispatcher.parse(reader, nh.getCommandSource());
            return dispatcher.getCompletionSuggestions(parse, cursor);
        });
        Suggestions s;
        try {
            s = future.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new ToolException("No completion within " + timeout + " ms (server did not answer)");
        } catch (Exception e) {
            throw new ToolException("Completion failed: " + e);
        }
        o.addProperty("source", "client-tree");
        o.add("suggestions", toJson(s));
        o.add("range", range(s.getRange().getStart(), s.getRange().getEnd()));
        return ToolResult.json(o);
    }

    private static ClientPlayNetworkHandler handler() {
        ClientPlayNetworkHandler nh = MinecraftClient.getInstance().getNetworkHandler();
        if (nh == null || MinecraftClient.getInstance().player == null) throw new ToolException("Not in a world");
        return nh;
    }

    static JsonArray toJson(Suggestions s) {
        JsonArray arr = new JsonArray();
        for (Suggestion x : s.getList()) {
            arr.add(entry(x.getText(), x.getRange().getStart(), x.getRange().getEnd(),
                    x.getTooltip() == null ? null : x.getTooltip().getString()));
        }
        return arr;
    }

    static JsonObject entry(String text, int start, int end, String tooltip) {
        JsonObject j = new JsonObject();
        j.addProperty("text", text);
        j.addProperty("start", start);
        j.addProperty("end", end);
        j.addProperty("tooltip", tooltip);
        return j;
    }

    static JsonObject range(int start, int end) {
        JsonObject r = new JsonObject();
        r.addProperty("start", start);
        r.addProperty("end", end);
        return r;
    }
}
