package me.matl114.controllermcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Typed, validating accessor for tool arguments. Invalid input raises {@link ToolException}. */
public final class Args {
    private final JsonObject obj;

    public Args(JsonObject obj) {
        this.obj = obj == null ? new JsonObject() : obj;
    }

    public JsonObject raw() {
        return obj;
    }

    public boolean has(String key) {
        return obj.has(key) && !obj.get(key).isJsonNull();
    }

    public String string(String key, String def) {
        if (!has(key)) return def;
        JsonElement e = obj.get(key);
        if (!e.isJsonPrimitive()) throw new ToolException("'" + key + "' must be a string");
        return e.getAsString();
    }

    public String requireString(String key) {
        String s = string(key, null);
        if (s == null) throw new ToolException("Missing required argument '" + key + "'");
        return s;
    }

    public String mode(String key, String def, String... allowed) {
        String v = string(key, def);
        if (v == null) throw new ToolException("Missing required argument '" + key + "'");
        for (String a : allowed) {
            if (a.equalsIgnoreCase(v)) return a;
        }
        throw new ToolException("'" + key + "' must be one of " + String.join(", ", allowed) + " (got '" + v + "')");
    }

    public Double dbl(String key) {
        if (!has(key)) return null;
        try {
            double d = obj.get(key).getAsDouble();
            if (!Double.isFinite(d)) throw new ToolException("'" + key + "' must be finite");
            return d;
        } catch (NumberFormatException | UnsupportedOperationException | IllegalStateException e) {
            throw new ToolException("'" + key + "' must be a number");
        }
    }

    public double dbl(String key, double def) {
        Double d = dbl(key);
        return d == null ? def : d;
    }

    public double requireDbl(String key) {
        Double d = dbl(key);
        if (d == null) throw new ToolException("Missing required argument '" + key + "'");
        return d;
    }

    public Long lng(String key) {
        Double d = dbl(key);
        if (d == null) return null;
        if (d != Math.rint(d)) throw new ToolException("'" + key + "' must be an integer");
        return d.longValue();
    }

    public long lng(String key, long def) {
        Long l = lng(key);
        return l == null ? def : l;
    }

    public int integer(String key, int def, int min, int max) {
        long v = lng(key, def);
        if (v < min || v > max) {
            throw new ToolException("'" + key + "' must be in [" + min + ", " + max + "] (got " + v + ")");
        }
        return (int) v;
    }

    public int requireInt(String key) {
        Long l = lng(key);
        if (l == null) throw new ToolException("Missing required argument '" + key + "'");
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) throw new ToolException("'" + key + "' out of range");
        return l.intValue();
    }

    public boolean bool(String key, boolean def) {
        if (!has(key)) return def;
        JsonElement e = obj.get(key);
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) return e.getAsBoolean();
        if (e.isJsonPrimitive()) {
            String s = e.getAsString().toLowerCase(Locale.ROOT);
            if (s.equals("true")) return true;
            if (s.equals("false")) return false;
        }
        throw new ToolException("'" + key + "' must be a boolean");
    }

    public List<String> strings(String key) {
        List<String> out = new ArrayList<>();
        if (!has(key)) return out;
        JsonElement e = obj.get(key);
        if (e.isJsonArray()) {
            JsonArray arr = e.getAsJsonArray();
            for (JsonElement x : arr) out.add(x.getAsString());
        } else if (e.isJsonPrimitive()) {
            for (String s : e.getAsString().split(",")) {
                if (!s.isBlank()) out.add(s.trim());
            }
        } else {
            throw new ToolException("'" + key + "' must be an array of strings");
        }
        return out;
    }
}
