package me.matl114.controllermcp.via;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Reflection-based adapter over different ViaFabricPlus generations so the MCP surface does not depend
 * on which ViaFabricPlus build is installed.
 *
 * <ul>
 *   <li>{@code api}: 4.x+ {@code com.viaversion.viafabricplus.ViaFabricPlus.getImpl()} ({@code ViaFabricPlusBase})</li>
 *   <li>{@code protocoltranslator}: {@code com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator}
 *       static accessors (4.x internal / 1.21.x builds without the API module)</li>
 *   <li>{@code legacy}: 3.x {@code de.florianmichael.viafabricplus.protocoltranslator.ProtocolTranslator}</li>
 * </ul>
 */
public final class ViaAdapter {
    private static final String PROTOCOL_VERSION_CLASS = "com.viaversion.viaversion.api.protocol.version.ProtocolVersion";
    private static volatile ViaAdapter instance;

    private final String kind;
    private final Object target; // instance for 'api', null for static variants
    private final Method getTarget;
    private final Method setTarget;
    private final Method setTargetRevert; // may be null
    private final Class<?> protocolVersionClass;

    private ViaAdapter(String kind, Object target, Method get, Method set, Method setRevert, Class<?> pv) {
        this.kind = kind;
        this.target = target;
        this.getTarget = get;
        this.setTarget = set;
        this.setTargetRevert = setRevert;
        this.protocolVersionClass = pv;
    }

    /** @return the adapter, or {@code null} if ViaFabricPlus is not installed or no API generation matched. */
    public static ViaAdapter get() {
        ViaAdapter a = instance;
        if (a == null && FabricLoader.getInstance().isModLoaded("viafabricplus")) {
            synchronized (ViaAdapter.class) {
                if (instance == null) instance = create();
                a = instance;
            }
        }
        return a;
    }

    public static String unavailableReason() {
        if (!FabricLoader.getInstance().isModLoaded("viafabricplus")) {
            return "ViaFabricPlus is not installed";
        }
        return get() == null ? "ViaFabricPlus is installed but no supported API was found" : null;
    }

    private static ViaAdapter create() {
        Class<?> pv;
        try {
            pv = Class.forName(PROTOCOL_VERSION_CLASS);
        } catch (Throwable t) {
            return null;
        }
        // 1) Public API (ViaFabricPlus 4.x+)
        try {
            Class<?> vfp = Class.forName("com.viaversion.viafabricplus.ViaFabricPlus");
            Object impl = vfp.getMethod("getImpl").invoke(null);
            if (impl != null) {
                Class<?> base = Class.forName("com.viaversion.viafabricplus.api.ViaFabricPlusBase");
                return new ViaAdapter("api", impl, base.getMethod("getTargetVersion"),
                        base.getMethod("setTargetVersion", pv), optional(base, "setTargetVersion", pv, boolean.class), pv);
            }
        } catch (Throwable ignored) {
            // try next generation
        }
        for (String[] candidate : new String[][] {
            {"protocoltranslator", "com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator"},
            {"legacy", "de.florianmichael.viafabricplus.protocoltranslator.ProtocolTranslator"}
        }) {
            try {
                Class<?> pt = Class.forName(candidate[1]);
                return new ViaAdapter(candidate[0], null, pt.getMethod("getTargetVersion"),
                        pt.getMethod("setTargetVersion", pv), optional(pt, "setTargetVersion", pv, boolean.class), pv);
            } catch (Throwable ignored) {
                // try next generation
            }
        }
        return null;
    }

    private static Method optional(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    public String kind() {
        return kind;
    }

    public Proto getTargetVersion() {
        try {
            return Proto.of(getTarget.invoke(target));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to read ViaFabricPlus target version", unwrap(e));
        }
    }

    public void setTargetVersion(Object protocolVersion, Boolean revertOnDisconnect) {
        try {
            if (revertOnDisconnect != null && setTargetRevert != null) {
                setTargetRevert.invoke(target, protocolVersion, revertOnDisconnect);
            } else {
                setTarget.invoke(target, protocolVersion);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to set ViaFabricPlus target version", unwrap(e));
        }
    }

    /**
     * Target version of one connection channel ({@code getTargetVersion(Channel)} on the API instance or the
     * static ProtocolTranslator), falling back to the global target. Null if it cannot be read.
     */
    public Proto targetVersionOf(Object channel) {
        try {
            Class<?> channelClass = Class.forName("io.netty.channel.Channel");
            Method m = target != null
                    ? target.getClass().getMethod("getTargetVersion", channelClass)
                    : getTarget.getDeclaringClass().getMethod("getTargetVersion", channelClass);
            m.setAccessible(true);
            return Proto.of(m.invoke(target, channel));
        } catch (ReflectiveOperationException | RuntimeException e) {
            try {
                return getTargetVersion();
            } catch (RuntimeException e2) {
                return null;
            }
        }
    }

    public boolean supportsRevertOnDisconnect() {
        return setTargetRevert != null;
    }

    /** All registered protocol versions (ViaVersion registry). */
    @SuppressWarnings("unchecked")
    public List<Proto> listProtocols() {
        try {
            List<Object> raw = (List<Object>) protocolVersionClass.getMethod("getProtocols").invoke(null);
            List<Proto> out = new ArrayList<>(raw.size());
            for (Object o : raw) out.add(Proto.of(o));
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to enumerate protocol versions", unwrap(e));
        }
    }

    /**
     * Resolves a request ({@code "1.8.x"}, {@code "1.20.1"}, or a protocol number like {@code "47"}) to a
     * registered ProtocolVersion instance; never constructs new version objects.
     */
    public Object resolve(String query) {
        String q = query.trim();
        try {
            for (Object o : (List<?>) protocolVersionClass.getMethod("getProtocols").invoke(null)) {
                Proto p = Proto.of(o);
                if (p.name().equalsIgnoreCase(q)) return o;
            }
            if (q.matches("-?\\d+")) {
                int num = Integer.parseInt(q);
                if ((boolean) protocolVersionClass.getMethod("isRegistered", int.class).invoke(null, num)) {
                    return protocolVersionClass.getMethod("getProtocol", int.class).invoke(null, num);
                }
                return null;
            }
            return protocolVersionClass.getMethod("getClosest", String.class).invoke(null, q);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to resolve protocol version '" + query + "'", unwrap(e));
        }
    }

    private static Throwable unwrap(ReflectiveOperationException e) {
        return e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : e;
    }

    /** Plain snapshot of a ViaVersion ProtocolVersion. */
    public record Proto(String name, int version, Object handle) {
        public static Proto of(Object pv) {
            if (pv == null) return new Proto("unknown", -1, null);
            try {
                String name = (String) pv.getClass().getMethod("getName").invoke(pv);
                int version = (int) pv.getClass().getMethod("getVersion").invoke(pv);
                return new Proto(name, version, pv);
            } catch (ReflectiveOperationException e) {
                return new Proto(String.valueOf(pv), -1, pv);
            }
        }
    }
}
