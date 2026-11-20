// Compile-only stub of the original JsMacros (xyz.wagyourtail) API: signatures copied from the 1.21.11
// sources and checked against the 1.9.3 jar; only members with identical descriptors in both. Never packaged; the real classes are used at runtime when that JsMacros build is installed.
package xyz.wagyourtail.jsmacros.core.language;

import java.io.File;

public abstract class BaseScriptContext<T> {
    // Assigned in the constructor so javac does not inline it as a compile-time constant.
    public final long startTime;

    protected BaseScriptContext() {
        startTime = 0L;
    }

    public Thread getMainThread() {
        throw new AssertionError();
    }

    public synchronized boolean isContextClosed() {
        throw new AssertionError();
    }

    public synchronized void closeContext() {
        throw new AssertionError();
    }

    public File getFile() {
        throw new AssertionError();
    }
}
