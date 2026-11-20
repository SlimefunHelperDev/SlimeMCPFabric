package me.matl114.controllermcp.integration.jsmacros;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.loader.api.FabricLoader;

/**
 * JsMacros integration across JsMacros generations, following SlimefunHelper's {@code jsApi.JsMacrosBridge}
 * pattern: one interface, one implementation per API package, chosen by which mod is installed. Each
 * implementation is the only code that links against its JsMacros package, so a missing flavor never loads.
 *
 * <ul>
 *   <li>{@link JsMacrosCe}: JsMacros CE, package {@code com.jsmacrosce.jsmacros}, mod id {@code jsmacrosce}</li>
 *   <li>{@link JsMacrosXyz}: original JsMacros, package {@code xyz.wagyourtail.jsmacros}, mod id {@code jsmacros}</li>
 * </ul>
 */
public interface JsMacrosBridge {
    String flavor();

    Path macroFolder();

    JsonObject status();

    JsonArray contexts();

    JsonArray listFiles(int limit);

    CompletableFuture<JsonObject> runFile(String relative);

    CompletableFuture<JsonObject> runCode(String language, String code);

    int stop(Integer index);

    /** The bridge for the installed JsMacros, or {@code null} when none is installed. */
    static JsMacrosBridge get() {
        return Holder.INSTANCE;
    }

    /** Mod id of the installed flavor, or null. */
    static String installedFlavor() {
        FabricLoader l = FabricLoader.getInstance();
        if (l.isModLoaded("jsmacrosce")) return "jsmacrosce";
        if (l.isModLoaded("jsmacros")) return "jsmacros";
        return null;
    }

    final class Holder {
        static final JsMacrosBridge INSTANCE = create();

        private Holder() {}

        private static JsMacrosBridge create() {
            String flavor = installedFlavor();
            if (flavor == null) return null;
            return flavor.equals("jsmacrosce") ? new JsMacrosCe() : new JsMacrosXyz();
        }
    }
}
