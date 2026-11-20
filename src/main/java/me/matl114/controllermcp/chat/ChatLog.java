package me.matl114.controllermcp.chat;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import me.matl114.controllermcp.ControllerMcpClient;
import net.minecraft.client.gui.hud.MessageIndicator;
import net.minecraft.text.Text;

/**
 * Ordered log of every message added to the {@code ChatHud}, each with a monotonically increasing
 * sequence number. Unlike vanilla's 100-line ChatHud buffer it is not affected by {@code /clear} or line
 * wrapping and lets agents read "everything after sequence N" as a cursor.
 */
public final class ChatLog {
    private static final ChatLog INSTANCE = new ChatLog();

    public record Entry(long seq, long timeMillis, String text, String json, String indicator) {
        public JsonObject toJson(boolean includeJson) {
            JsonObject o = new JsonObject();
            o.addProperty("seq", seq);
            o.addProperty("timeMillis", timeMillis);
            o.addProperty("text", text);
            if (indicator != null) o.addProperty("indicator", indicator);
            if (includeJson && json != null) o.addProperty("component", json);
            return o;
        }
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long nextSeq = 1;
    private long dropped;

    public static ChatLog get() {
        return INSTANCE;
    }

    public synchronized void record(Text message, MessageIndicator indicator) {
        String json;
        try {
            json = net.minecraft.text.TextCodecs.CODEC
                    .encodeStart(com.mojang.serialization.JsonOps.INSTANCE, message)
                    .result()
                    .map(Object::toString)
                    .orElse(null);
        } catch (Throwable t) {
            json = null;
        }
        String ind = indicator == null ? null : indicator.loggedName();
        entries.addLast(new Entry(nextSeq++, System.currentTimeMillis(), message.getString(), json, ind));
        int cap = Math.max(100, ControllerMcpClient.config().chatLogCapacity);
        while (entries.size() > cap) {
            entries.removeFirst();
            dropped++;
        }
    }

    /** Sequence number that the next recorded message will get. */
    public synchronized long nextSeq() {
        return nextSeq;
    }

    public synchronized long oldestSeq() {
        return entries.isEmpty() ? nextSeq : entries.peekFirst().seq();
    }

    public synchronized long droppedCount() {
        return dropped;
    }

    public synchronized int size() {
        return entries.size();
    }

    /** Entries with {@code seq >= fromSeq}, oldest first, at most {@code limit}. */
    public synchronized List<Entry> since(long fromSeq, int limit) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.seq() >= fromSeq) {
                out.add(e);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /** The newest {@code limit} entries, oldest first. */
    public synchronized List<Entry> latest(int limit) {
        List<Entry> all = new ArrayList<>(entries);
        return new ArrayList<>(all.subList(Math.max(0, all.size() - limit), all.size()));
    }
}
