package me.matl114.controllermcp.integration.slimefunhelper;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.tools.JsonConvert;
import me.matl114.hacks.api.BaseModule;
import net.minecraft.client.MinecraftClient;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.modules.HackModules;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.Ref;

/**
 * The only class touching SlimefunHelper types; loaded only when the {@code slimefunhelper} mod is present.
 * Exposes module groups/modules, toggling through each module's bound enable flag, and its editable settings.
 * Client thread.
 */
public final class SlimefunHelperBridge {
    private SlimefunHelperBridge() {}

    private static Field nameField;

    static String moduleName(BaseModule m) {
        try {
            if (nameField == null) {
                nameField = BaseModule.class.getDeclaredField("name");
                nameField.setAccessible(true);
            }
            return String.valueOf(nameField.get(m));
        } catch (ReflectiveOperationException e) {
            return m.getClass().getSimpleName();
        }
    }

    private static Map<String, ModuleGroup> groups() {
        if (HackModules.main == null) throw new ToolException("SlimefunHelper modules are not initialized yet");
        return HackModules.main.getModuleGroups();
    }

    public static JsonObject list(String groupFilter) {
        JsonObject o = new JsonObject();
        o.addProperty("available", true);
        JsonArray groups = new JsonArray();
        int total = 0;
        for (Map.Entry<String, ModuleGroup> g : groups().entrySet()) {
            if (groupFilter != null && !g.getKey().equalsIgnoreCase(groupFilter)) continue;
            JsonObject jg = new JsonObject();
            jg.addProperty("group", g.getKey());
            JsonArray mods = new JsonArray();
            for (BaseModule m : g.getValue().getModules()) {
                mods.add(describe(g.getKey(), m));
                total++;
            }
            jg.add("modules", mods);
            groups.add(jg);
        }
        o.addProperty("moduleCount", total);
        o.add("groups", groups);
        return o;
    }

    private static JsonObject describe(String group, BaseModule m) {
        JsonObject j = new JsonObject();
        j.addProperty("name", moduleName(m));
        j.addProperty("group", group);
        j.addProperty("class", m.getClass().getName());
        j.addProperty("active", m.isActive());
        j.addProperty("hasEnableFlag", m.hasBindFlag());
        if (m.hasBindFlag()) j.addProperty("enabled", m.getBindFlag().get());
        j.addProperty("removed", m.isRemoved());
        j.addProperty("hasSettings", m.hasEditableConfig());
        return j;
    }

    /** Finds a module by name (case-insensitive), optionally "group/name". */
    public static BaseModule find(String query) {
        String group = null;
        String name = query;
        int slash = query.indexOf('/');
        if (slash > 0) {
            group = query.substring(0, slash);
            name = query.substring(slash + 1);
        }
        List<BaseModule> matches = new ArrayList<>();
        for (Map.Entry<String, ModuleGroup> g : groups().entrySet()) {
            if (group != null && !g.getKey().equalsIgnoreCase(group)) continue;
            for (BaseModule m : g.getValue().getModules()) {
                if (moduleName(m).equalsIgnoreCase(name)) matches.add(m);
            }
        }
        if (matches.isEmpty()) throw new ToolException("No SlimefunHelper module '" + query + "'; see action=list");
        if (matches.size() > 1) throw new ToolException("Module name '" + query + "' is ambiguous; use 'group/name'");
        return matches.get(0);
    }

    private static String groupOf(BaseModule m) {
        for (Map.Entry<String, ModuleGroup> g : groups().entrySet()) {
            if (g.getValue().getModules().contains(m)) return g.getKey();
        }
        return null;
    }

    public static JsonObject get(String query) {
        BaseModule m = find(query);
        JsonObject o = describe(groupOf(m), m);
        JsonArray settings = new JsonArray();
        for (BaseModule.WrapperConfigRef<?> w : m.getEditableConfig()) {
            settings.add(setting(w));
        }
        o.add("settings", settings);
        return o;
    }

    private static JsonObject setting(BaseModule.WrapperConfigRef<?> w) {
        JsonObject s = new JsonObject();
        s.addProperty("key", w.keyName());
        s.addProperty("path", String.join(".", w.path()));
        Ref<?> ref = w.ref();
        Object value = ref.getValue();
        s.addProperty("type", value == null ? ref.getClass().getSimpleName() : value.getClass().getSimpleName());
        s.add("value", JsonConvert.toJson(value instanceof Enum<?> || value == null || isSimple(value) ? value : String.valueOf(value)));
        s.addProperty("editable", value == null || isSimple(value) || value instanceof Enum<?>);
        s.addProperty("visible", w.shouldShow());
        s.addProperty("experimental", w.experimental());
        return s;
    }

    private static boolean isSimple(Object v) {
        return v instanceof Boolean || v instanceof Number || v instanceof String;
    }

    /** Sets the module's enable flag; returns the module description afterwards. */
    public static JsonObject setEnabled(String query, Boolean enabled) {
        BaseModule m = find(query);
        if (!m.hasBindFlag()) throw new ToolException("Module '" + query + "' has no enable flag (always-on or command-driven)");
        FlagRef flag = m.getBindFlag();
        boolean target = enabled == null ? !flag.get() : enabled;
        if (!flag.validateUpdateValue(target)) throw new ToolException("SlimefunHelper rejected the change (validator)");
        flag.setValue(Boolean.valueOf(target));
        JsonObject o = describe(groupOf(m), m);
        o.addProperty("requested", target);
        return o;
    }

    /**
     * client_command provider=slimefunhelper: SlimefunHelper's own client commands. The prefix is read from
     * MainCommand.MAIN_PREFIX (default "!!", typed as "/!!" in chat); a leading "/<prefix>" or "<prefix>" in args is
     * removed and the rest goes to MainCommand.dispatchClientCommand, exactly as SlimefunHelper's chat hook does.
     * Returns the command line as a player would type it.
     */
    /** SlimefunHelper's command prefix as typed in chat ("/" + MainCommand.MAIN_PREFIX). */
    public static String commandPrefix() {
        return "/" + me.matl114.managers.command.MainCommand.MAIN_PREFIX;
    }

    /**
     * client_command suggest: SlimefunHelper's own completion (MainCommand.tabCompleteClientCommand) on
     * "/<prefix><command>". Ranges refer to that input.
     */
    public static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(String input, int cursor) {
        return me.matl114.managers.command.MainCommand.tabCompleteClientCommand(input, cursor);
    }

    /** Normalizes args to "/<prefix><command>" (prefix removed first if present). */
    public static String normalizedInput(String args) {
        String prefix = me.matl114.managers.command.MainCommand.MAIN_PREFIX;
        String body = args.stripLeading();
        if (body.startsWith("/" + prefix)) body = body.substring(prefix.length() + 1);
        else if (body.startsWith(prefix)) body = body.substring(prefix.length());
        return "/" + prefix + body;
    }

    public static String dispatchCommand(String args) {
        if (MinecraftClient.getInstance().player == null) throw new ToolException("SlimefunHelper commands need a player (join a world first)");
        String prefix = me.matl114.managers.command.MainCommand.MAIN_PREFIX;
        String body = args.strip();
        if (body.startsWith("/" + prefix)) body = body.substring(prefix.length() + 1);
        else if (body.startsWith(prefix)) body = body.substring(prefix.length());
        body = body.strip();
        if (body.isEmpty()) throw new ToolException("Empty SlimefunHelper command");
        me.matl114.managers.command.MainCommand.dispatchClientCommand(body);
        return "/" + prefix + body;
    }
}
