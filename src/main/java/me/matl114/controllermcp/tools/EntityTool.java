package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.Vec3d;

public final class EntityTool implements McpTool {
    @Override
    public String name() {
        return "entity";
    }

    @Override
    public String description() {
        return "Entities tracked by the client world. mode=list: all entities; mode=range: entities within "
                + "'radius' of x,y,z (default: the player), sorted by distance. Both return only uuid, type and "
                + "coordinates, optionally filtered by 'types' (e.g. 'minecraft:zombie'), paged with offset/limit "
                + "and with the real 'total'. mode=detail: everything the client knows about the entity with "
                + "'uuid' (health, equipment, effects, velocity...). Data the server did not sync is unavailable.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("mode", "Query mode", "list", "range", "detail")
                .str("uuid", "Entity UUID (detail mode)")
                .num("x", "Range center X (default player)")
                .num("y", "Range center Y")
                .num("z", "Range center Z")
                .num("radius", "Range radius in blocks (default 16, max 512)")
                .strArray("types", "Optional entity type id filter")
                .bool("includePlayer", "Include the local player (default false)")
                .integer("offset", "Paging offset (default 0)")
                .integer("limit", "Paging size (default 200, max 2000)")
                .required("mode")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String mode = args.mode("mode", null, "list", "range", "detail");
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            ClientWorld world = Json.requireWorld(client);
            if (mode.equals("detail")) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(args.requireString("uuid"));
                } catch (IllegalArgumentException e) {
                    throw new ToolException("Invalid UUID: " + args.string("uuid", ""));
                }
                for (Entity e : world.getEntities()) {
                    if (e.getUuid().equals(uuid)) {
                        JsonObject o = new JsonObject();
                        o.addProperty("found", true);
                        o.addProperty("dimension", Json.dimension(world));
                        o.add("entity", Json.entityDetail(e));
                        return o;
                    }
                }
                JsonObject o = new JsonObject();
                o.addProperty("found", false);
                o.addProperty("note", "No entity with this UUID is tracked by the client (unloaded, dead or out of range)");
                return o;
            }
            List<String> types = args.strings("types").stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
            boolean includePlayer = args.bool("includePlayer", false);
            List<Entity> matched = new ArrayList<>();
            Vec3d center = null;
            double radius = 0;
            if (mode.equals("range")) {
                if (args.has("x") || args.has("y") || args.has("z")) {
                    center = new Vec3d(args.requireDbl("x"), args.requireDbl("y"), args.requireDbl("z"));
                } else {
                    center = Json.requirePlayer(client).getEntityPos();
                }
                radius = args.dbl("radius", 16);
                if (radius <= 0 || radius > 512) throw new ToolException("'radius' must be in (0, 512]");
            }
            double r2 = radius * radius;
            for (Entity e : world.getEntities()) {
                if (!includePlayer && e == client.player) continue;
                if (!types.isEmpty() && !types.contains(Registries.ENTITY_TYPE.getId(e.getType()).toString())) continue;
                if (center != null && e.getEntityPos().squaredDistanceTo(center) > r2) continue;
                matched.add(e);
            }
            if (center != null) {
                Vec3d c = center;
                matched.sort(Comparator.comparingDouble(e -> e.getEntityPos().squaredDistanceTo(c)));
            }
            int offset = args.integer("offset", 0, 0, Integer.MAX_VALUE);
            int limit = args.integer("limit", 200, 1, 2000);
            JsonObject o = new JsonObject();
            o.addProperty("dimension", Json.dimension(world));
            o.addProperty("total", matched.size());
            int from = Math.min(offset, matched.size());
            int to = Math.min(matched.size(), from + limit);
            JsonArray arr = new JsonArray();
            for (Entity e : matched.subList(from, to)) arr.add(Json.entitySummary(e));
            o.addProperty("offset", from);
            o.add("entities", arr);
            o.addProperty("nextOffset", to < matched.size() ? to : null);
            if (to < matched.size()) {
                o.addProperty("note", "More results; call again with offset=" + to
                        + " (entity set may change between calls)");
            }
            return o;
        }));
    }
}
