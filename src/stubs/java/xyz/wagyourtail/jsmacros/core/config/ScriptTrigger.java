// Compile-only stub of the original JsMacros (xyz.wagyourtail) API: signatures copied from the 1.21.11
// sources and checked against the 1.9.3 jar; only members with identical descriptors in both. Never packaged; the real classes are used at runtime when that JsMacros build is installed.
package xyz.wagyourtail.jsmacros.core.config;

public class ScriptTrigger {
    // The String overload exists in JsMacros 1.9.x and 2.0 (the File/Path overloads differ between them).
    public ScriptTrigger(TriggerType triggerType, String event, String scriptFile, boolean enabled, boolean joined) {}

    public enum TriggerType {
        KEY_FALLING,
        KEY_RISING,
        KEY_BOTH,
        EVENT
    }
}
