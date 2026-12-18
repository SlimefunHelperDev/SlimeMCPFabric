package me.matl114.controllermcp.integration.slimefunhelper;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.matl114.controllermcp.config.ConfigNamespace;
import me.matl114.controllermcp.tools.JsonConvert;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.modules.HackModules;
import me.matl114.managers.config.Ref;

/**
 * The {@code slimefunhelper} config namespace: every module's enable flag and editable settings.
 *
 * <pre>
 * slimefunhelper:&lt;group&gt;.&lt;module&gt;.enabled
 * slimefunhelper:&lt;group&gt;.&lt;module&gt;.settings.&lt;setting path&gt;
 * </pre>
 * Values are typed JSON (boolean, number, string, enum constant name); other setting types are read-only. Changes
 * go through each setting's validators and SlimefunHelper's own persistence. Reset uses each setting's default.
 * Client thread only.
 */
public final class SlimefunHelperConfigNamespace implements ConfigNamespace {
    @Override
    public String name() {
        return "slimefunhelper";
    }

    private static Map<String, ModuleGroup> groups() {
        if (HackModules.main == null) throw new IllegalArgumentException("SlimefunHelper modules are not initialized yet");
        return HackModules.main.getModuleGroups();
    }

    @Override
    public JsonObject content() {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, ModuleGroup> g : groups().entrySet()) {
            JsonObject group = new JsonObject();
            for (BaseModule m : g.getValue().getModules()) {
                JsonObject mod = new JsonObject();
                if (m.hasBindFlag()) mod.addProperty("enabled", m.getBindFlag().get());
                if (m.hasEditableConfig()) {
                    JsonObject settings = new JsonObject();
                    for (WrapperConfigRef<?> w : m.getEditableConfig()) {
                        put(settings, w.keyName().split("\\."), valueJson(w.ref()));
                    }
                    mod.add("settings", settings);
                }
                group.add(SlimefunHelperBridge.moduleName(m), mod);
            }
            root.add(g.getKey(), group);
        }
        return root;
    }

    private static void put(JsonObject root, String[] path, JsonElement value) {
        JsonObject cur = root;
        for (int i = 0; i < path.length - 1; i++) {
            JsonElement next = cur.get(path[i]);
            if (next == null || !next.isJsonObject()) {
                next = new JsonObject();
                cur.add(path[i], next);
            }
            cur = next.getAsJsonObject();
        }
        cur.add(path[path.length - 1], value);
    }

    private static JsonElement valueJson(Ref<?> ref) {
        Object v = ref.getValue();
        if (v == null || v instanceof Boolean || v instanceof Number || v instanceof String || v instanceof Enum<?>) {
            return JsonConvert.toJson(v instanceof Enum<?> e ? e.name() : v);
        }
        try {
            return JsonConvert.toJson(ref.getAsPrimitive());
        } catch (Exception e) {
            return JsonConvert.toJson(String.valueOf(v));
        }
    }

    // ---------------------------------------------------------------- resolution

    private record Target(BaseModule module, Ref<?> ref, String path) {}

    private static BaseModule module(String group, String name, String path) {
        ModuleGroup g = groups().get(group);
        if (g == null) throw new IllegalArgumentException("Unknown SlimefunHelper group '" + group + "' in slimefunhelper:" + path);
        for (BaseModule m : g.getModules()) {
            if (SlimefunHelperBridge.moduleName(m).equals(name)) return m;
        }
        throw new IllegalArgumentException("Unknown module '" + name + "' in group '" + group + "' (slimefunhelper:" + path + ")");
    }

    /** Leaf target: &lt;group&gt;.&lt;module&gt;.enabled or &lt;group&gt;.&lt;module&gt;.settings.&lt;key&gt;. */
    private static Target leaf(String path) {
        String[] s = path.split("\\.", -1);
        if (s.length < 3) throw new IllegalArgumentException("Expected <group>.<module>.enabled|settings.<key>: slimefunhelper:" + path);
        BaseModule m = module(s[0], s[1], path);
        if (s.length == 3 && s[2].equals("enabled")) {
            if (!m.hasBindFlag()) throw new IllegalArgumentException("Module " + s[1] + " has no enable flag");
            return new Target(m, m.getBindFlag(), path);
        }
        if (s.length >= 4 && s[2].equals("settings")) {
            String key = String.join(".", java.util.Arrays.copyOfRange(s, 3, s.length));
            for (WrapperConfigRef<?> w : m.getEditableConfig()) {
                if (w.keyName().equals(key)) return new Target(m, w.ref(), path);
            }
            throw new IllegalArgumentException("Module " + s[1] + " has no setting '" + key + "' (slimefunhelper:" + path + ")");
        }
        throw new IllegalArgumentException("Expected <group>.<module>.enabled|settings.<key>: slimefunhelper:" + path);
    }

    /** All targets under a selector path ("" = everything). */
    private static List<Target> under(String path) {
        List<Target> out = new ArrayList<>();
        String[] s = path.isEmpty() ? new String[0] : path.split("\\.", -1);
        for (Map.Entry<String, ModuleGroup> g : groups().entrySet()) {
            if (s.length >= 1 && !g.getKey().equals(s[0])) continue;
            for (BaseModule m : g.getValue().getModules()) {
                String name = SlimefunHelperBridge.moduleName(m);
                if (s.length >= 2 && !name.equals(s[1])) continue;
                String base = g.getKey() + "." + name;
                boolean wantFlag = s.length <= 2 || (s.length == 3 && s[2].equals("enabled"));
                boolean wantSettings = s.length <= 2 || s[2].equals("settings");
                if (wantFlag && m.hasBindFlag()) out.add(new Target(m, m.getBindFlag(), base + ".enabled"));
                if (wantSettings) {
                    String prefix = s.length > 3 ? String.join(".", java.util.Arrays.copyOfRange(s, 3, s.length)) : "";
                    for (WrapperConfigRef<?> w : m.getEditableConfig()) {
                        if (prefix.isEmpty() || w.keyName().equals(prefix) || w.keyName().startsWith(prefix + ".")) {
                            out.add(new Target(m, w.ref(), base + ".settings." + w.keyName()));
                        }
                    }
                }
            }
        }
        if (out.isEmpty() && !path.isEmpty()) throw new IllegalArgumentException("Nothing to reset at slimefunhelper:" + path);
        return out;
    }

    // ---------------------------------------------------------------- modify / reset

    private record Change(Ref<Object> ref, Object value) {}

    @Override
    @SuppressWarnings("unchecked")
    public Runnable prepareModify(Map<String, JsonElement> modifications) {
        List<Change> changes = new ArrayList<>();
        for (var e : modifications.entrySet()) {
            Target t = leaf(e.getKey());
            Ref<Object> ref = (Ref<Object>) t.ref();
            Object parsed = parse(ref.getValue(), e.getValue(), e.getKey());
            if (!ref.validateUpdateValue(parsed)) {
                throw new IllegalArgumentException("SlimefunHelper rejected " + e.getValue() + " for slimefunhelper:" + e.getKey());
            }
            changes.add(new Change(ref, parsed));
        }
        return () -> changes.forEach(c -> c.ref().setValue(c.value()));
    }

    @Override
    public Runnable prepareReset(List<String> paths) {
        List<Ref<?>> refs = new ArrayList<>();
        for (String p : paths) {
            for (Target t : under(p)) {
                if (t.ref().hasDefaultValue()) refs.add(t.ref());
            }
        }
        return () -> refs.forEach(Ref::resetValue);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object parse(Object current, JsonElement v, String path) {
        String where = "slimefunhelper:" + path;
        if (v == null || !v.isJsonPrimitive()) throw new IllegalArgumentException("Expected a boolean/number/string for " + where);
        var p = v.getAsJsonPrimitive();
        try {
            if (current instanceof Boolean) {
                if (p.isBoolean()) return p.getAsBoolean();
                String s = p.getAsString().trim().toLowerCase(Locale.ROOT);
                if (s.equals("true") || s.equals("false")) return Boolean.valueOf(s);
                throw new IllegalArgumentException("Expected true/false for " + where);
            }
            if (current instanceof Integer) return Integer.valueOf(p.getAsString().trim());
            if (current instanceof Long) return Long.valueOf(p.getAsString().trim());
            if (current instanceof Double) return Double.valueOf(p.getAsString().trim());
            if (current instanceof Float) return Float.valueOf(p.getAsString().trim());
            if (current instanceof String) return p.getAsString();
            if (current instanceof Enum<?> e) {
                Class<? extends Enum> type = e.getDeclaringClass();
                for (Object c : type.getEnumConstants()) {
                    if (((Enum<?>) c).name().equalsIgnoreCase(p.getAsString().trim())) return c;
                }
                throw new IllegalArgumentException("Expected one of " + java.util.Arrays.toString(type.getEnumConstants()) + " for " + where);
            }
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("'" + p.getAsString() + "' is not a valid "
                    + current.getClass().getSimpleName() + " for " + where);
        }
        throw new IllegalArgumentException("Setting type " + (current == null ? "null" : current.getClass().getSimpleName())
                + " is read-only through the config protocol (" + where + ")");
    }
}
