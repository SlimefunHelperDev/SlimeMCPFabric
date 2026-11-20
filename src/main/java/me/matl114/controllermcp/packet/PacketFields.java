package me.matl114.controllermcp.packet;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.netty.buffer.ByteBuf;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.controllermcp.tools.Json;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;

/**
 * Readable view of a packet object: its instance fields in declaration order (record components for records),
 * with common Minecraft types converted. Names are the runtime (Yarn in dev) field names; the byte-exact protocol
 * encoding is the entry's {@code data}.
 */
final class PacketFields {
    private static final int MAX_DEPTH = 4;
    private static final int MAX_ITEMS = 64;
    private static final int MAX_STRING = 1000;
    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private PacketFields() {}

    static JsonObject describe(Object packet) {
        return object(packet, 0);
    }

    private static JsonObject object(Object o, int depth) {
        JsonObject out = new JsonObject();
        if (o instanceof Record r) {
            for (RecordComponent c : r.getClass().getRecordComponents()) {
                try {
                    var accessor = c.getAccessor();
                    accessor.setAccessible(true);
                    out.add(c.getName(), value(accessor.invoke(r), depth + 1));
                } catch (ReflectiveOperationException | RuntimeException e) {
                    out.addProperty(c.getName(), "<" + e.getClass().getSimpleName() + ">");
                }
            }
            return out;
        }
        for (Field f : fields(o.getClass())) {
            try {
                out.add(f.getName(), value(f.get(o), depth + 1));
            } catch (ReflectiveOperationException | RuntimeException e) {
                out.addProperty(f.getName(), "<" + e.getClass().getSimpleName() + ">");
            }
        }
        return out;
    }

    private static List<Field> fields(Class<?> type) {
        return FIELDS.computeIfAbsent(type, t -> {
            List<Class<?>> chain = new ArrayList<>();
            for (Class<?> c = t; c != null && c != Object.class && c != Record.class; c = c.getSuperclass()) chain.add(0, c);
            List<Field> list = new ArrayList<>();
            for (Class<?> c : chain) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                    try {
                        f.setAccessible(true);
                        list.add(f);
                    } catch (RuntimeException ignored) {
                        // inaccessible field: skip
                    }
                }
            }
            return list;
        });
    }

    private static JsonElement value(Object v, int depth) {
        if (v == null) return JsonNull.INSTANCE;
        if (v instanceof Boolean b) return new JsonPrimitive(b);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? new JsonPrimitive(n) : new JsonPrimitive(String.valueOf(d));
        }
        if (v instanceof Character c) return new JsonPrimitive(c);
        if (v instanceof CharSequence s) return new JsonPrimitive(truncate(s.toString()));
        if (v instanceof Enum<?> e) return new JsonPrimitive(e.name());
        if (v instanceof UUID || v instanceof Identifier) return new JsonPrimitive(v.toString());
        if (v instanceof RegistryKey<?> k) return new JsonPrimitive(k.getValue().toString());
        if (v instanceof Text t) return new JsonPrimitive(truncate(t.getString()));
        if (v instanceof BlockPos p) return Json.pos(p);
        if (v instanceof Vec3d p) return Json.vec(p);
        if (v instanceof ChunkPos p) {
            JsonObject o = new JsonObject();
            o.addProperty("x", p.x);
            o.addProperty("z", p.z);
            return o;
        }
        if (v instanceof ItemStack s) return Json.item(s);
        if (v instanceof RegistryEntry<?> e) {
            return new JsonPrimitive(e.getKey().map(k -> k.getValue().toString()).orElseGet(() -> String.valueOf(e.value())));
        }
        if (v instanceof Optional<?> opt) return opt.isPresent() ? value(opt.get(), depth) : JsonNull.INSTANCE;
        if (v instanceof OptionalInt opt) return opt.isPresent() ? new JsonPrimitive(opt.getAsInt()) : JsonNull.INSTANCE;
        if (v instanceof byte[] bytes) return new JsonPrimitive(PacketDebugger.hex(bytes.length > 256 ? java.util.Arrays.copyOf(bytes, 256) : bytes)
                + (bytes.length > 256 ? "...(" + bytes.length + " bytes)" : ""));
        if (v instanceof ByteBuf buf) return new JsonPrimitive("<ByteBuf " + buf.readableBytes() + " bytes>");
        if (depth > MAX_DEPTH) return new JsonPrimitive(truncate(String.valueOf(v)));
        if (v instanceof Collection<?> c) {
            JsonArray a = new JsonArray();
            for (Object x : c) {
                if (a.size() >= MAX_ITEMS) {
                    a.add("...(" + c.size() + " total)");
                    break;
                }
                a.add(value(x, depth + 1));
            }
            return a;
        }
        if (v instanceof Map<?, ?> m) {
            JsonObject o = new JsonObject();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (o.size() >= MAX_ITEMS) break;
                o.add(String.valueOf(e.getKey()), value(e.getValue(), depth + 1));
            }
            return o;
        }
        if (v.getClass().isArray()) {
            JsonArray a = new JsonArray();
            int n = Array.getLength(v);
            for (int i = 0; i < Math.min(n, MAX_ITEMS); i++) a.add(value(Array.get(v, i), depth + 1));
            if (n > MAX_ITEMS) a.add("...(" + n + " total)");
            return a;
        }
        String pkg = v.getClass().getPackageName();
        if (v instanceof Record || pkg.startsWith("net.minecraft")) return object(v, depth);
        return new JsonPrimitive(truncate(String.valueOf(v)));
    }

    private static String truncate(String s) {
        return s.length() > MAX_STRING ? s.substring(0, MAX_STRING) + "..." : s;
    }
}
