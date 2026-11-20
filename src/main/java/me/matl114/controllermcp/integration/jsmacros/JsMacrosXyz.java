package me.matl114.controllermcp.integration.jsmacros;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import me.matl114.controllermcp.mcp.ToolException;
import xyz.wagyourtail.jsmacros.core.Core;
import xyz.wagyourtail.jsmacros.core.config.ScriptTrigger;
import xyz.wagyourtail.jsmacros.core.extensions.Extension;
import xyz.wagyourtail.jsmacros.core.language.BaseScriptContext;
import xyz.wagyourtail.jsmacros.core.language.BaseWrappedException;

/**
 * Original JsMacros ({@code xyz.wagyourtail}, mod id {@code jsmacros}), compiled against stubs that contain only
 * members with identical descriptors in JsMacros 1.9.x and 2.0. The parts that differ between those versions
 * are resolved reflectively:
 *
 * <ul>
 *   <li>core instance: {@code JsMacrosClient.clientCore} (2.0) or {@code JsMacros.core} (1.9.x)</li>
 *   <li>languages: {@code ExtensionLoader.getAllLanguageExtensions()} (2.0, {@code LanguageExtension}) or
 *       {@code getAllExtensions()} whose elements carry {@code getPriority}/{@code defaultFileExtension} (1.9.x)</li>
 *   <li>{@code getExtensionForFile} (return type changed from {@code Extension} to {@code LanguageExtension})</li>
 *   <li>extension name: {@code getExtensionName()} (2.0) or {@code getLanguageImplName()} (1.9.x)</li>
 * </ul>
 */
final class JsMacrosXyz implements JsMacrosBridge {
    private Core<?, ?> cachedCore;

    @Override
    public String flavor() {
        return "jsmacros";
    }

    private Core<?, ?> core() {
        if (cachedCore != null) return cachedCore;
        for (String[] holder : new String[][] {
            {"xyz.wagyourtail.jsmacros.client.JsMacrosClient", "clientCore"},
            {"xyz.wagyourtail.jsmacros.client.JsMacros", "core"}
        }) {
            try {
                Object core = Class.forName(holder[0]).getField(holder[1]).get(null);
                if (core != null) return cachedCore = (Core<?, ?>) core;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // try the next JsMacros generation
            }
        }
        throw new ToolException("JsMacros core not found (unsupported JsMacros version or not initialized yet)");
    }

    private static Object invoke(Object target, String method, Class<?>[] types, Object... args) {
        try {
            Method m = target.getClass().getMethod(method, types);
            m.setAccessible(true); // implementation classes may be non-public
            return m.invoke(target, args);
        } catch (NoSuchMethodException e) {
            return NoSuch.INSTANCE;
        } catch (ReflectiveOperationException e) {
            throw new ToolException("JsMacros call " + method + " failed: " + e.getCause());
        }
    }

    /** getExtensionName() in JsMacros 2.0, getLanguageImplName() in 1.9.x. */
    private static String extensionName(Object ext) {
        Object n = invoke(ext, "getExtensionName", new Class<?>[0]);
        if (n == NoSuch.INSTANCE) n = invoke(ext, "getLanguageImplName", new Class<?>[0]);
        return n == NoSuch.INSTANCE ? ext.getClass().getName() : String.valueOf(n);
    }

    private enum NoSuch {
        INSTANCE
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
        Object languages = invoke(core.extensions, "getAllLanguageExtensions", new Class<?>[0]);
        Collection<?> langs = languages instanceof Collection<?> c ? c : core.extensions.getAllExtensions();
        JsonArray arr = new JsonArray();
        for (Object l : langs) {
            Object ext = invoke(l, "defaultFileExtension", new Class<?>[0]);
            if (ext == NoSuch.INSTANCE) continue; // library extension, not a language
            JsonObject j = new JsonObject();
            j.addProperty("name", extensionName(l));
            j.addProperty("fileExtension", String.valueOf(ext));
            Object priority = invoke(l, "getPriority", new Class<?>[0]);
            if (priority instanceof Number n) j.addProperty("priority", n);
            arr.add(j);
        }
        o.add("languages", arr);
        JsonArray exts = new JsonArray();
        for (Extension e : core.extensions.getAllExtensions()) exts.add(extensionName(e));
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

    @Override
    public CompletableFuture<JsonObject> runFile(String relative) {
        Path root = macroFolder();
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) throw new ToolException("'file' must stay inside the macro folder " + root);
        if (!Files.isRegularFile(file)) throw new ToolException("Macro file not found: " + file);
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Core<?, ?> core = core();
        String rel = root.relativize(file).toString();
        core.exec(new ScriptTrigger(ScriptTrigger.TriggerType.EVENT, "", rel, true, false), null,
                () -> done.complete(ok()), t -> done.complete(fail(core, t)));
        return done;
    }

    @Override
    public CompletableFuture<JsonObject> runCode(String language, String code) {
        Core<?, ?> core = core();
        String ext = language.startsWith(".") ? language : "." + language;
        Object handler = invoke(core.extensions, "getExtensionForFile", new Class<?>[] {File.class}, new File(ext));
        if (handler == null || handler == NoSuch.INSTANCE) {
            throw new ToolException("No JsMacros language extension handles '" + language + "'; see action=status");
        }
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        core.exec(language, code, null, null, () -> done.complete(ok()), t -> done.complete(fail(core, t)));
        return done;
    }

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
