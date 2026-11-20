package me.matl114.controllermcp.integration.jsrunner;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.tools.JsonConvert;
import me.matl114.jsrunner.api.JsDriver;
import me.matl114.jsrunner.api.JsRequest;
import me.matl114.jsrunner.api.JsResult;
import me.matl114.jsrunner.api.JsRunner;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

/** The only class touching the JsRunner API; loaded only when the {@code jsrunner} mod is present. */
public final class JsRunnerBridge {
    private JsRunnerBridge() {}

    /** Loads the driver (may block while the engine starts). Call off the client thread. */
    public static JsonObject ensureLoaded() {
        JsDriver d;
        try {
            d = JsRunner.driver();
        } catch (IllegalStateException e) {
            throw new ToolException(e.getMessage());
        }
        JsonObject o = new JsonObject();
        o.addProperty("driver", d.name());
        o.addProperty("version", d.version());
        JsonArray langs = new JsonArray();
        d.languages().forEach(langs::add);
        o.add("languages", langs);
        return o;
    }

    /** Evaluates on the calling thread. {@code session} null = fresh context. */
    public static JsonObject eval(String language, String code, String session, long timeoutMillis) {
        JsRequest req = JsRequest.of(code)
                .language(language)
                .sourceName("execute_js." + language)
                .timeoutMillis(timeoutMillis)
                .session(session)
                .workingDirectory(FabricLoader.getInstance().getGameDir())
                .bind("mc", MinecraftClient.getInstance())
                .bind("runtimeNamespace", FabricLoader.getInstance().getMappingResolver().getCurrentRuntimeNamespace());
        JsResult r = JsRunner.eval(req);
        JsonObject o = new JsonObject();
        o.addProperty("ok", r.ok());
        o.addProperty("millis", r.millis());
        if (r.ok()) {
            o.add("value", JsonConvert.toJson(r.value()));
            o.addProperty("valueType", r.valueType());
        } else {
            o.addProperty("error", r.error());
            if (r.errorStack() != null) o.addProperty("stack", r.errorStack());
            o.addProperty("timedOut", r.timedOut());
        }
        o.addProperty("output", r.output());
        o.addProperty("session", session);
        return o;
    }

    public static JsonArray sessions() {
        JsonArray a = new JsonArray();
        JsRunner.sessions().forEach(a::add);
        return a;
    }

    public static boolean closeSession(String id) {
        return JsRunner.closeSession(id);
    }
}
