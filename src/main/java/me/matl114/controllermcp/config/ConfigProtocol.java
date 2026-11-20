package me.matl114.controllermcp.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.matl114.controllermcp.mcp.ToolException;

/**
 * The slime-mcp config protocol (slime-mcp-config-protocol/remote-config-protocol.md) over a set of namespaces.
 *
 * <ul>
 *   <li>GET_CONFIG {"ns": {}} -> CONFIG_CONTENT {"ns": {...}}; {} selects all namespaces; a nested selector such as
 *       {"ns": {"a": {"b": {}}}} returns only that subtree.</li>
 *   <li>MODIFY_CONFIG {"ns:a.b": value} -> CONFIG_MODIFY_CONFIRM {"ns:a.b": value as stored}; all entries are
 *       validated before anything changes (all or nothing).</li>
 *   <li>RESET_CONFIG {"ns": {}} (or a nested selector) -> CONFIG_CONTENT of the reset subtrees.</li>
 * </ul>
 * Values whose field name contains password/token/secret are redacted in responses.
 */
public final class ConfigProtocol {
    public static final String REDACTED = "<redacted>";

    public interface Hooks {
        /** Persist all namespaces after a change. */
        void save();

        /** Called after commit with the changed namespaces (e.g. module re-sync). */
        void afterCommit(List<String> namespaces, Map<String, List<String>> paths);
    }

    private ConfigProtocol() {}

    public static synchronized JsonObject handle(String request, JsonObject payload, Map<String, ConfigNamespace> namespaces,
                                                 Hooks hooks) {
        JsonObject out = new JsonObject();
        switch (request) {
            case "GET_CONFIG" -> {
                out.addProperty("response", "CONFIG_CONTENT");
                out.add("payload", select(payload, namespaces));
            }
            case "MODIFY_CONFIG" -> {
                out.addProperty("response", "CONFIG_MODIFY_CONFIRM");
                out.add("payload", modify(payload, namespaces, hooks));
            }
            case "RESET_CONFIG" -> {
                out.addProperty("response", "CONFIG_CONTENT");
                out.add("payload", reset(payload, namespaces, hooks));
            }
            default -> throw new ToolException("Unknown request " + request);
        }
        JsonArray ns = new JsonArray();
        namespaces.keySet().forEach(ns::add);
        out.add("namespaces", ns);
        return out;
    }

    private static ConfigNamespace namespace(Map<String, ConfigNamespace> namespaces, String name) {
        ConfigNamespace n = namespaces.get(name);
        if (n == null) throw new ToolException("Unknown config namespace '" + name + "' (available: " + namespaces.keySet() + ")");
        return n;
    }

    private static JsonObject select(JsonObject payload, Map<String, ConfigNamespace> namespaces) {
        JsonObject out = new JsonObject();
        if (payload.isEmpty()) {
            for (ConfigNamespace n : namespaces.values()) out.add(n.name(), redact(n.content()));
            return out;
        }
        for (var e : payload.entrySet()) {
            ConfigNamespace n = namespace(namespaces, e.getKey());
            out.add(n.name(), redact(subtree(n.content(), selector(e.getValue(), e.getKey()), e.getKey())));
        }
        return out;
    }

    private static JsonObject selector(JsonElement e, String where) {
        if (e == null || !e.isJsonObject()) throw new ToolException("Selector for '" + where + "' must be a JSON object ({} = all)");
        return e.getAsJsonObject();
    }

    /** Copy of tree restricted to the selector ({} = everything below). */
    private static JsonElement subtree(JsonElement tree, JsonObject sel, String where) {
        if (sel.isEmpty()) return tree.deepCopy();
        if (!tree.isJsonObject()) throw new ToolException("'" + where + "' is a value, not a section; use {} to select it");
        JsonObject out = new JsonObject();
        for (var e : sel.entrySet()) {
            String path = where + "." + e.getKey();
            JsonElement child = tree.getAsJsonObject().get(e.getKey());
            if (child == null) throw new ToolException("Unknown config path " + path.replaceFirst("\\.", ":"));
            out.add(e.getKey(), subtree(child, selector(e.getValue(), path), path));
        }
        return out;
    }

    private static JsonObject modify(JsonObject payload, Map<String, ConfigNamespace> namespaces, Hooks hooks) {
        if (payload.isEmpty()) throw new ToolException("MODIFY_CONFIG payload is empty");
        if (payload.size() > 256) throw new ToolException("At most 256 modifications per request");
        Map<String, Map<String, JsonElement>> byNs = new LinkedHashMap<>();
        for (var e : payload.entrySet()) {
            String key = e.getKey();
            int sep = key.indexOf(':');
            if (sep <= 0 || sep == key.length() - 1) {
                throw new ToolException("Expected '<namespace>:<a.b.c>' key, got '" + key + "'");
            }
            String ns = key.substring(0, sep), path = key.substring(sep + 1);
            namespace(namespaces, ns);
            byNs.computeIfAbsent(ns, k -> new LinkedHashMap<>()).put(path, e.getValue());
        }
        List<Runnable> commits = new ArrayList<>();
        try {
            for (var e : byNs.entrySet()) commits.add(namespaces.get(e.getKey()).prepareModify(e.getValue()));
        } catch (IllegalArgumentException ex) {
            throw new ToolException(ex.getMessage() + " (nothing was changed)");
        }
        commits.forEach(Runnable::run);
        hooks.save();
        Map<String, List<String>> paths = new LinkedHashMap<>();
        byNs.forEach((k, v) -> paths.put(k, new ArrayList<>(v.keySet())));
        hooks.afterCommit(new ArrayList<>(byNs.keySet()), paths);
        JsonObject confirm = new JsonObject();
        for (var e : byNs.entrySet()) {
            JsonObject content = namespaces.get(e.getKey()).content();
            for (String path : e.getValue().keySet()) {
                JsonElement v = at(content, path);
                confirm.add(e.getKey() + ":" + path, isSecret(path) && v != null && !v.isJsonNull() ? new JsonPrimitive(REDACTED)
                        : redact(v == null ? com.google.gson.JsonNull.INSTANCE : v));
            }
        }
        return confirm;
    }

    private static JsonObject reset(JsonObject payload, Map<String, ConfigNamespace> namespaces, Hooks hooks) {
        if (payload.isEmpty()) throw new ToolException("RESET_CONFIG needs at least one namespace, e.g. {\"ns\": {}}");
        Map<String, List<String>> paths = new LinkedHashMap<>();
        for (var e : payload.entrySet()) {
            namespace(namespaces, e.getKey());
            List<String> list = new ArrayList<>();
            collectPaths(selector(e.getValue(), e.getKey()), "", list);
            paths.put(e.getKey(), list);
        }
        List<Runnable> commits = new ArrayList<>();
        try {
            for (var e : paths.entrySet()) commits.add(namespaces.get(e.getKey()).prepareReset(e.getValue()));
        } catch (IllegalArgumentException ex) {
            throw new ToolException(ex.getMessage() + " (nothing was changed)");
        }
        commits.forEach(Runnable::run);
        hooks.save();
        hooks.afterCommit(new ArrayList<>(paths.keySet()), paths);
        return select(payload, namespaces);
    }

    private static void collectPaths(JsonObject sel, String prefix, List<String> out) {
        if (sel.isEmpty()) {
            out.add(prefix);
            return;
        }
        for (var e : sel.entrySet()) {
            String p = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            collectPaths(selector(e.getValue(), p), p, out);
        }
    }

    private static JsonElement at(JsonObject root, String path) {
        JsonElement cur = root;
        for (String part : path.split("\\.")) {
            if (cur == null || !cur.isJsonObject()) return null;
            cur = cur.getAsJsonObject().get(part);
        }
        return cur;
    }

    public static boolean isSecret(String fieldOrPath) {
        String last = fieldOrPath.substring(fieldOrPath.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return last.contains("password") || last.contains("token") || last.contains("secret");
    }

    /** Replaces non-empty secret values with REDACTED (copy). */
    public static JsonElement redact(JsonElement e) {
        if (e == null || !e.isJsonObject() && !e.isJsonArray()) return e;
        if (e.isJsonArray()) {
            JsonArray a = new JsonArray();
            for (JsonElement x : e.getAsJsonArray()) a.add(redact(x));
            return a;
        }
        JsonObject o = new JsonObject();
        for (var en : e.getAsJsonObject().entrySet()) {
            JsonElement v = en.getValue();
            boolean secretValue = isSecret(en.getKey()) && v.isJsonPrimitive() && !v.getAsString().isEmpty();
            o.add(en.getKey(), secretValue ? new JsonPrimitive(REDACTED) : redact(v));
        }
        return o;
    }
}
