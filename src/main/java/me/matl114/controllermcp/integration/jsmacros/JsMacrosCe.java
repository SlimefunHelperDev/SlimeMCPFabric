package me.matl114.controllermcp.integration.jsmacros;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.jsmacrosce.jsmacros.client.JsMacrosClient;
import com.jsmacrosce.jsmacros.core.Core;
import com.jsmacrosce.jsmacros.core.config.ScriptTrigger;
import com.jsmacrosce.jsmacros.core.extensions.Extension;
import com.jsmacrosce.jsmacros.core.extensions.LanguageExtension;
import com.jsmacrosce.jsmacros.core.language.BaseScriptContext;
import com.jsmacrosce.jsmacros.core.language.BaseWrappedException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import me.matl114.controllermcp.mcp.ToolException;

/** JsMacros CE ({@code com.jsmacrosce}, mod id {@code jsmacrosce}) implementation. Loaded only when CE is present. */
final class JsMacrosCe implements JsMacrosBridge {
    @Override
    public String flavor() {
        return "jsmacrosce";
    }

    private Core<?, ?> core() {
        Core<?, ?> core = JsMacrosClient.clientCore;
        if (core == null) throw new ToolException("JsMacros core is not initialized yet");
        return core;
    }

    @Override
    public Path macroFolder() {
        return core().config.macroFolder.toPath().toAbsolutePath().normalize();
    }

    @Override
    public JsonObject status() {
        Core<?, ?> core = core();
        JsonObject o = new JsonObject();
        o.addProperty("available", true);
        o.addProperty("flavor", flavor());
        o.addProperty("macroFolder", macroFolder().toString());
        JsonArray langs = new JsonArray();
        for (LanguageExtension l : core.extensions.getAllLanguageExtensions()) {
            JsonObject j = new JsonObject();
            j.addProperty("name", l.getExtensionName());
            j.addProperty("fileExtension", l.defaultFileExtension());
            j.addProperty("priority", l.getPriority());
            langs.add(j);
        }
        o.add("languages", langs);
        JsonArray exts = new JsonArray();
        for (Extension e : core.extensions.getAllExtensions()) exts.add(e.getExtensionName());
        o.add("extensions", exts);
        o.add("running", contexts());
        return o;
    }

    @Override
    public JsonArray contexts() {
        JsonArray arr = new JsonArray();
        int i = 0;
        for (BaseScriptContext<?> ctx : new ArrayList<>(core().getContexts())) {
            JsonObject j = new JsonObject();
            j.addProperty("index", i++);
            File f = ctx.getFile();
            j.addProperty("file", f == null ? null : f.toString());
            j.addProperty("startTime", ctx.startTime);
            j.addProperty("runningMillis", System.currentTimeMillis() - ctx.startTime);
            Thread t = ctx.getMainThread();
            j.addProperty("thread", t == null ? null : t.getName());
            j.addProperty("closed", ctx.isContextClosed());
            arr.add(j);
        }
        return arr;
    }

    /** Macro files under the macro folder (relative paths), at most {@code limit}. */
    @Override
    public JsonArray listFiles(int limit) {
        Path root = macroFolder();
        JsonArray arr = new JsonArray();
        if (!Files.isDirectory(root)) return arr;
        try (Stream<Path> s = Files.walk(root, 8)) {
            s.filter(Files::isRegularFile).limit(limit).forEach(p -> arr.add(root.relativize(p).toString().replace('\\', '/')));
        } catch (IOException e) {
            throw new ToolException("Could not list macro folder: " + e.getMessage());
        }
        return arr;
    }

    /** Runs a macro file (relative to the macro folder). Completes with {ok, error} when the script ends. */
    @Override
    public CompletableFuture<JsonObject> runFile(String relative) {
        Path root = macroFolder();
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) throw new ToolException("'file' must stay inside the macro folder " + root);
        if (!Files.isRegularFile(file)) throw new ToolException("Macro file not found: " + file);
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Core<?, ?> core = core();
        core.exec(new ScriptTrigger(ScriptTrigger.TriggerType.EVENT, "", root.relativize(file), true, false), null,
                () -> done.complete(ok()), t -> done.complete(fail(core, t)));
        return done;
    }

    /** Runs inline code in the given language (e.g. "js" for the Graal JS extension). */
    @Override
    public CompletableFuture<JsonObject> runCode(String language, String code) {
        Core<?, ?> core = core();
        String ext = language.startsWith(".") ? language : "." + language;
        if (core.extensions.getExtensionForFile(new File(ext)) == null) {
            throw new ToolException("No JsMacros language extension handles '" + language + "'; see action=status");
        }
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        core.exec(language, code, null, null, () -> done.complete(ok()), t -> done.complete(fail(core, t)));
        return done;
    }

    /** Closes running script contexts: all, or the one at {@code index} of {@link #contexts()}. */
    @Override
    public int stop(Integer index) {
        List<BaseScriptContext<?>> list = new ArrayList<>(core().getContexts());
        if (index != null) {
            if (index < 0 || index >= list.size()) throw new ToolException("No running context at index " + index);
            list.get(index).closeContext();
            return 1;
        }
        list.forEach(BaseScriptContext::closeContext);
        return list.size();
    }

    private static JsonObject ok() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    private static JsonObject fail(Core<?, ?> core, Throwable t) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        String message;
        try {
            BaseWrappedException<?> w = core.wrapException(t);
            message = w == null ? String.valueOf(t) : describe(w);
        } catch (Throwable e) {
            message = String.valueOf(t);
        }
        o.addProperty("error", message);
        return o;
    }

    private static String describe(BaseWrappedException<?> w) {
        StringBuilder sb = new StringBuilder(String.valueOf(w.message));
        BaseWrappedException<?> next = w.next;
        int n = 0;
        while (next != null && n++ < 8) {
            sb.append("\n  at ").append(next.location != null ? next.location : next.message);
            next = next.next;
        }
        return sb.toString();
    }
}
