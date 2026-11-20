// Compile-only stub of the original JsMacros (xyz.wagyourtail) API: signatures copied from the 1.21.11
// sources and checked against the 1.9.3 jar; only members with identical descriptors in both. Never packaged; the real classes are used at runtime when that JsMacros build is installed.
package xyz.wagyourtail.jsmacros.core;

import java.io.File;
import java.util.Set;
import java.util.function.Consumer;
import xyz.wagyourtail.jsmacros.core.config.ConfigManager;
import xyz.wagyourtail.jsmacros.core.config.ScriptTrigger;
import xyz.wagyourtail.jsmacros.core.event.BaseEvent;
import xyz.wagyourtail.jsmacros.core.extensions.ExtensionLoader;
import xyz.wagyourtail.jsmacros.core.language.BaseScriptContext;
import xyz.wagyourtail.jsmacros.core.language.BaseWrappedException;
import xyz.wagyourtail.jsmacros.core.language.EventContainer;

public class Core<T, U> {
    public final ExtensionLoader extensions = null;
    public final ConfigManager config = null;

    public Set<BaseScriptContext<?>> getContexts() {
        throw new AssertionError();
    }

    public EventContainer<?> exec(ScriptTrigger macro, BaseEvent event, Runnable then, Consumer<Throwable> catcher) {
        throw new AssertionError();
    }

    public EventContainer<?> exec(String lang, String script, File fakeFile, BaseEvent event, Runnable then, Consumer<Throwable> catcher) {
        throw new AssertionError();
    }

    public BaseWrappedException<?> wrapException(Throwable ex) {
        throw new AssertionError();
    }
}
