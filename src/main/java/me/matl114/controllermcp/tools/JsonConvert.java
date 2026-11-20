package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.lang.reflect.Array;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;

/** Converts arbitrary Java values (script results) to JSON with depth/size limits. */
public final class JsonConvert {
    private static final int MAX_DEPTH = 6;
    private static final int MAX_ITEMS = 1000;

    private JsonConvert() {}

    public static JsonElement toJson(Object v) {
        return toJson(v, 0, new IdentityHashMap<>());
    }

    private static JsonElement toJson(Object v, int depth, IdentityHashMap<Object, Boolean> seen) {
        if (v == null) return JsonNull.INSTANCE;
        if (v instanceof Boolean b) return new JsonPrimitive(b);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? new JsonPrimitive(n) : new JsonPrimitive(String.valueOf(d));
        }
        if (v instanceof CharSequence || v instanceof Character || v instanceof Enum<?>) return new JsonPrimitive(v.toString());
        if (v instanceof JsonElement e) return e;
        if (depth >= MAX_DEPTH || seen.containsKey(v)) return describe(v);
        seen.put(v, true);
        try {
            if (v instanceof Map<?, ?> m) {
                JsonObject o = new JsonObject();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (o.size() >= MAX_ITEMS) break;
                    o.add(String.valueOf(e.getKey()), toJson(e.getValue(), depth + 1, seen));
                }
                return o;
            }
            if (v instanceof Collection<?> c) {
                JsonArray a = new JsonArray();
                for (Object x : c) {
                    if (a.size() >= MAX_ITEMS) break;
                    a.add(toJson(x, depth + 1, seen));
                }
                return a;
            }
            if (v.getClass().isArray()) {
                JsonArray a = new JsonArray();
                int n = Math.min(Array.getLength(v), MAX_ITEMS);
                for (int i = 0; i < n; i++) a.add(toJson(Array.get(v, i), depth + 1, seen));
                return a;
            }
            return describe(v);
        } finally {
            seen.remove(v);
        }
    }

    /** Java objects that are not collections become {javaClass, toString}. */
    private static JsonElement describe(Object v) {
        JsonObject o = new JsonObject();
        o.addProperty("javaClass", v.getClass().getName());
        String s;
        try {
            s = String.valueOf(v);
        } catch (Throwable t) {
            s = "<toString failed: " + t + ">";
        }
        o.addProperty("toString", s.length() > 2000 ? s.substring(0, 2000) + "..." : s);
        return o;
    }
}
