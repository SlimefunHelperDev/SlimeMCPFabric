// Compile-only stub of the original JsMacros (xyz.wagyourtail) API: signatures copied from the 1.21.11
// sources and checked against the 1.9.3 jar; only members with identical descriptors in both. Never packaged; the real classes are used at runtime when that JsMacros build is installed.
package xyz.wagyourtail.jsmacros.core.extensions;

import java.util.Set;

public class ExtensionLoader {
    // Stable across JsMacros 1.9.x and 2.0 (same descriptor). Language-specific lookups differ between
    // versions and are done reflectively by JsMacrosXyz.
    public Set<Extension> getAllExtensions() {
        throw new AssertionError();
    }
}
