package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.McpConfig;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

public final class WorldTool implements McpTool {
    /** Default "rare ore" filter for mode=ores. */
    private static final List<String> DEFAULT_ORES = List.of(
            "#minecraft:diamond_ores",
            "#minecraft:emerald_ores",
            "#minecraft:gold_ores",
            "#minecraft:lapis_ores",
            "#minecraft:redstone_ores",
            "minecraft:ancient_debris");

    private static final int MAX_CACHED_SCANS = 8;
    private final Map<String, ScanResult> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ScanResult> eldest) {
            return size() > MAX_CACHED_SCANS;
        }
    };

    @Override
    public String name() {
        return "world";
    }

    @Override
    public String description() {
        return "Client-side world queries. mode=block: block state, block entity NBT, biome and light at x,y,z. "
                + "mode=scan: find blocks matching 'blocks' (ids like 'minecraft:chest' or tags like "
                + "'#minecraft:logs') inside a box (x1..z2) or a cube around x,y,z (default: player) with 'radius'. "
                + "mode=ores: like scan with a rare-ore filter (diamond/emerald/gold/lapis/redstone ores, ancient "
                + "debris) unless 'blocks' is given. Scans only read chunks the client has loaded (no forced "
                + "loading; unloaded chunks are counted and reported), run across ticks, and return 'total' with "
                + "paged results: pass 'cursor' from the previous response to read the next page. Server-side "
                + "anti-xray or unsent chunks cannot be seen. mode=chunk: the client's copy of chunk 'chunkX','chunkZ' "
                + "('ySections': section Y values = blockY>>4, default all): sections encoded exactly as in the "
                + "level_chunk_with_light packet (per section: short non-empty block count, block-state paletted "
                + "container, biome paletted container) in the reported 'protocol' version, concatenated, zlib-"
                + "compressed like packet compression and base64 in 'data'; 'sections' gives each section's offset/"
                + "length in the uncompressed data; 'blockStates' and 'biomes' map the ids that occur to names; "
                + "'blockEntities' lists block entities in those sections (NBT unless includeNbt=false). "
                + "mode=biome: biome id and registry raw id at x,y,z (default: player), with temperature and "
                + "precipitation. mode=metadata: world registry key, dimension type, difficulty (+locked), hardcore, "
                + "time, weather, height bounds, sea level, spawn, debug/flat.";
    }

    @Override
    public JsonObject inputSchema() {
        JsonObject schema = Schema.object()
                .enumStr("mode", "Query mode", "block", "scan", "ores", "chunk", "biome", "metadata")
                .integer("x", "Block X (block mode) or scan center X")
                .integer("y", "Block Y (block mode) or scan center Y")
                .integer("z", "Block Z (block mode) or scan center Z")
                .integer("radius", "Scan: horizontal half-size around the center (default 32, max 256)")
                .integer("yRadius", "Scan: vertical half-size (default = radius)")
                .integer("x1", "Scan box corner 1 X").integer("y1", "Scan box corner 1 Y").integer("z1", "Scan box corner 1 Z")
                .integer("x2", "Scan box corner 2 X").integer("y2", "Scan box corner 2 Y").integer("z2", "Scan box corner 2 Z")
                .strArray("blocks", "Scan filter: block ids or #tags")
                .str("cursor", "Continue a previous scan: the 'nextCursor' value")
                .integer("pageSize", "Matches per page (default 500, max 5000)")
                .bool("includeNbt", "Block and chunk mode: include block entity NBT (default true)")
                .integer("chunkX", "Chunk mode: chunk X (blockX >> 4)")
                .integer("chunkZ", "Chunk mode: chunk Z (blockZ >> 4)")
                .required("mode")
                .build();
        JsonObject ys = new JsonObject();
        ys.addProperty("type", "array");
        ys.addProperty("description", "Chunk mode: section Y values (blockY >> 4) to include (default: all sections)");
        JsonObject items = new JsonObject();
        items.addProperty("type", "integer");
        ys.add("items", items);
        schema.getAsJsonObject("properties").add("ySections", ys);
        return schema;
    }

    @Override
    public ToolResult call(Args args) {
        String mode = args.mode("mode", null, "block", "scan", "ores", "chunk", "biome", "metadata");
        if (mode.equals("metadata")) return ToolResult.json(ClientThread.call(WorldTool::metadata));
        if (mode.equals("biome")) return ToolResult.json(ClientThread.call(() -> biome(args)));
        if (mode.equals("chunk")) {
            int cx = args.requireInt("chunkX"), cz = args.requireInt("chunkZ");
            List<Integer> ys = new ArrayList<>();
            if (args.has("ySections")) {
                var arr = args.raw().get("ySections");
                if (!arr.isJsonArray()) throw new ToolException("'ySections' must be an array of integers");
                for (var e : arr.getAsJsonArray()) {
                    try {
                        ys.add(e.getAsInt());
                    } catch (RuntimeException ex) {
                        throw new ToolException("'ySections' must be an array of integers");
                    }
                }
            }
            boolean nbt = args.bool("includeNbt", true);
            return ToolResult.json(ClientThread.call(() -> ChunkDump.dump(
                    Json.requireWorld(MinecraftClient.getInstance()), cx, cz, ys, nbt)));
        }
        int pageSize = args.integer("pageSize", 500, 1, 5000);
        if (args.has("cursor")) {
            return page(args.requireString("cursor"), pageSize);
        }
        if (mode.equals("block")) {
            return ToolResult.json(ClientThread.call(() -> block(args)));
        }
        return scan(args, mode.equals("ores"), pageSize);
    }

    // ---------------------------------------------------------------- block

    private JsonObject block(Args args) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = Json.requireWorld(client);
        BlockPos pos = new BlockPos(args.requireInt("x"), args.requireInt("y"), args.requireInt("z"));
        JsonObject o = new JsonObject();
        o.addProperty("dimension", Json.dimension(world));
        o.add("pos", Json.pos(pos));
        boolean loaded = world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4);
        o.addProperty("chunkLoaded", loaded);
        o.addProperty("inHeightLimit", !world.isOutOfHeightLimit(pos));
        if (!loaded) {
            o.addProperty("note", "Chunk is not loaded on the client; block data unavailable");
            return o;
        }
        BlockState state = world.getBlockState(pos);
        o.add("block", Json.blockState(state));
        o.addProperty("isAir", state.isAir());
        o.addProperty("hardness", state.getHardness(world, pos));
        o.addProperty("luminance", state.getLuminance());
        o.addProperty("fluid", Registries.FLUID.getId(state.getFluidState().getFluid()).toString());
        BlockEntity be = world.getBlockEntity(pos);
        if (be != null) {
            JsonObject b = new JsonObject();
            b.addProperty("type", String.valueOf(Registries.BLOCK_ENTITY_TYPE.getId(be.getType())));
            if (args.bool("includeNbt", true)) {
                try {
                    b.addProperty("nbt", be.createNbtWithIdentifyingData(world.getRegistryManager()).toString());
                } catch (Throwable t) {
                    b.addProperty("nbtError", t.toString());
                }
            }
            o.add("blockEntity", b);
        }
        o.addProperty("biome", world.getBiome(pos).getIdAsString());
        o.addProperty("blockLight", world.getLightLevel(LightType.BLOCK, pos));
        o.addProperty("skyLight", world.getLightLevel(LightType.SKY, pos));
        JsonObject env = new JsonObject();
        env.addProperty("timeOfDay", world.getTimeOfDay());
        env.addProperty("time", world.getTime());
        env.addProperty("raining", world.isRaining());
        env.addProperty("thundering", world.isThundering());
        env.addProperty("bottomY", world.getBottomY());
        env.addProperty("topYInclusive", world.getTopYInclusive());
        o.add("environment", env);
        return o;
    }

    // ---------------------------------------------------------------- scan

    private record Match(int x, int y, int z, String id) {}

    private static final class ScanResult {
        final String id = UUID.randomUUID().toString().substring(0, 8);
        final JsonObject meta = new JsonObject();
        final List<Match> matches = new ArrayList<>();
        final Map<String, Integer> counts = new TreeMap<>();
        boolean truncated;
    }

    private ToolResult scan(Args args, boolean ores, int pageSize) {
        McpConfig cfg = ControllerMcpClient.config();
        List<String> filters = args.strings("blocks");
        if (filters.isEmpty()) {
            if (!ores) throw new ToolException("mode=scan requires 'blocks' (ids or #tags)");
            filters = DEFAULT_ORES;
        }
        Predicate<BlockState> predicate = buildPredicate(filters);
        List<String> filterCopy = filters;

        // Resolve the box on the client thread (center defaults to the player).
        int[] box = ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            ClientWorld world = Json.requireWorld(client);
            int minX, minY, minZ, maxX, maxY, maxZ;
            if (args.has("x1") || args.has("x2")) {
                int ax = args.requireInt("x1"), ay = args.requireInt("y1"), az = args.requireInt("z1");
                int bx = args.requireInt("x2"), by = args.requireInt("y2"), bz = args.requireInt("z2");
                minX = Math.min(ax, bx); maxX = Math.max(ax, bx);
                minY = Math.min(ay, by); maxY = Math.max(ay, by);
                minZ = Math.min(az, bz); maxZ = Math.max(az, bz);
            } else {
                BlockPos c;
                if (args.has("x") || args.has("y") || args.has("z")) {
                    c = new BlockPos(args.requireInt("x"), args.requireInt("y"), args.requireInt("z"));
                } else {
                    c = Json.requirePlayer(client).getBlockPos();
                }
                int r = args.integer("radius", 32, 0, 256);
                int ry = args.integer("yRadius", r, 0, 4096);
                minX = c.getX() - r; maxX = c.getX() + r;
                minZ = c.getZ() - r; maxZ = c.getZ() + r;
                minY = c.getY() - ry; maxY = c.getY() + ry;
            }
            minY = Math.max(minY, world.getBottomY());
            maxY = Math.min(maxY, world.getTopYInclusive());
            if (maxY < minY) throw new ToolException("Scan box is outside the world height limits");
            return new int[] {minX, minY, minZ, maxX, maxY, maxZ};
        });
        long volume = (long) (box[3] - box[0] + 1) * (box[4] - box[1] + 1) * (box[5] - box[2] + 1);
        if (volume > cfg.maxScanVolume) {
            throw new ToolException("Scan volume " + volume + " exceeds maxScanVolume " + cfg.maxScanVolume
                    + "; split the area into smaller boxes");
        }

        ScanResult result = new ScanResult();
        CompletableFuture<ScanResult> done = new CompletableFuture<>();
        ScanTask task = new ScanTask(box, predicate, result, done, cfg);
        ControllerMcpClient.addTickTask(task::step);
        // Generous timeout: ~ volume / per-tick budget ticks at 20 TPS, plus slack.
        long ticks = volume / Math.max(1, cfg.scanBlocksPerTick) + 1;
        ScanResult r = ClientThread.await(done, Math.max(cfg.clientThreadTimeoutMillis, ticks * 200 + 10_000));

        JsonArray f = new JsonArray();
        filterCopy.forEach(f::add);
        r.meta.add("filter", f);
        synchronized (cache) {
            cache.put(r.id, r);
        }
        return pageOf(r, 0, pageSize);
    }

    private final class ScanTask {
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final Predicate<BlockState> predicate;
        final ScanResult result;
        final CompletableFuture<ScanResult> done;
        final McpConfig cfg;
        final List<long[]> chunks = new ArrayList<>();
        int chunkIndex;
        int loaded, unloaded;
        String dimension;
        final BlockPos.Mutable mpos = new BlockPos.Mutable();

        ScanTask(int[] b, Predicate<BlockState> predicate, ScanResult result, CompletableFuture<ScanResult> done, McpConfig cfg) {
            minX = b[0]; minY = b[1]; minZ = b[2]; maxX = b[3]; maxY = b[4]; maxZ = b[5];
            this.predicate = predicate;
            this.result = result;
            this.done = done;
            this.cfg = cfg;
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                    chunks.add(new long[] {cx, cz});
                }
            }
        }

        /** @return true when finished (removes the tick task). */
        boolean step(MinecraftClient client) {
            if (done.isDone()) return true;
            ClientWorld world = client.world;
            if (world == null) {
                done.completeExceptionally(new ToolException("World unloaded during scan"));
                return true;
            }
            if (dimension == null) dimension = Json.dimension(world);
            else if (!dimension.equals(Json.dimension(world))) {
                done.completeExceptionally(new ToolException("Dimension changed during scan"));
                return true;
            }
            long budget = cfg.scanBlocksPerTick;
            try {
                while (chunkIndex < chunks.size() && budget > 0) {
                    long[] c = chunks.get(chunkIndex++);
                    budget -= scanChunk(world, (int) c[0], (int) c[1]);
                    if (result.truncated) break;
                }
            } catch (Throwable t) {
                done.completeExceptionally(t);
                return true;
            }
            if (chunkIndex >= chunks.size() || result.truncated) {
                JsonObject m = result.meta;
                m.addProperty("dimension", dimension);
                JsonObject box = new JsonObject();
                box.addProperty("minX", minX); box.addProperty("minY", minY); box.addProperty("minZ", minZ);
                box.addProperty("maxX", maxX); box.addProperty("maxY", maxY); box.addProperty("maxZ", maxZ);
                m.add("box", box);
                m.addProperty("volume", (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1));
                m.addProperty("chunksLoaded", loaded);
                m.addProperty("chunksUnloaded", unloaded);
                m.addProperty("chunksNotScanned", chunks.size() - chunkIndex);
                done.complete(result);
                return true;
            }
            return false;
        }

        private long scanChunk(ClientWorld world, int cx, int cz) {
            if (!world.getChunkManager().isChunkLoaded(cx, cz)) {
                unloaded++;
                return 16;
            }
            loaded++;
            WorldChunk chunk = world.getChunk(cx, cz);
            int x0 = Math.max(minX, cx << 4), x1 = Math.min(maxX, (cx << 4) + 15);
            int z0 = Math.max(minZ, cz << 4), z1 = Math.min(maxZ, (cz << 4) + 15);
            long examined = 0;
            ChunkSection[] sections = chunk.getSectionArray();
            for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                int idx = chunk.sectionCoordToIndex(sy);
                if (idx < 0 || idx >= sections.length) continue;
                ChunkSection section = sections[idx];
                int y0 = Math.max(minY, sy << 4), y1 = Math.min(maxY, (sy << 4) + 15);
                examined += (long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1);
                if (section == null || !section.hasAny(predicate)) continue;
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        for (int z = z0; z <= z1; z++) {
                            BlockState s = section.getBlockState(x & 15, y & 15, z & 15);
                            if (predicate.test(s)) {
                                if (result.matches.size() >= cfg.maxScanMatches) {
                                    result.truncated = true;
                                    return examined;
                                }
                                String id = Registries.BLOCK.getId(s.getBlock()).toString();
                                result.matches.add(new Match(x, y, z, id));
                                result.counts.merge(id, 1, Integer::sum);
                            }
                        }
                    }
                }
            }
            return Math.max(examined, 1);
        }
    }

    private static Predicate<BlockState> buildPredicate(List<String> filters) {
        Set<Block> blocks = new HashSet<>();
        List<TagKey<Block>> tags = new ArrayList<>();
        for (String f : filters) {
            boolean tag = f.startsWith("#");
            Identifier id = Identifier.tryParse(tag ? f.substring(1) : f);
            if (id == null) throw new ToolException("Invalid identifier: " + f);
            if (tag) {
                tags.add(TagKey.of(RegistryKeys.BLOCK, id));
            } else {
                if (!Registries.BLOCK.containsId(id)) throw new ToolException("Unknown block id: " + f);
                blocks.add(Registries.BLOCK.get(id));
            }
        }
        return state -> {
            if (blocks.contains(state.getBlock())) return true;
            for (TagKey<Block> t : tags) {
                if (state.isIn(t)) return true;
            }
            return false;
        };
    }

    // ---------------------------------------------------------------- paging

    private ToolResult page(String cursor, int pageSize) {
        int colon = cursor.lastIndexOf(':');
        if (colon <= 0) throw new ToolException("Malformed cursor: " + cursor);
        String id = cursor.substring(0, colon);
        int offset;
        try {
            offset = Integer.parseInt(cursor.substring(colon + 1));
        } catch (NumberFormatException e) {
            throw new ToolException("Malformed cursor: " + cursor);
        }
        ScanResult r;
        synchronized (cache) {
            r = cache.get(id);
        }
        if (r == null) throw new ToolException("Scan '" + id + "' expired from the cache; run the scan again");
        return pageOf(r, offset, pageSize);
    }

    private static ToolResult pageOf(ScanResult r, int offset, int pageSize) {
        JsonObject o = r.meta.deepCopy();
        o.addProperty("scanId", r.id);
        o.addProperty("total", r.matches.size());
        o.addProperty("truncated", r.truncated);
        if (r.truncated) {
            o.addProperty("truncatedReason", "maxScanMatches reached; remaining area was not scanned. Narrow the "
                    + "box or filter to get complete results.");
        }
        JsonObject counts = new JsonObject();
        r.counts.forEach(counts::addProperty);
        o.add("counts", counts);
        int from = Math.min(Math.max(0, offset), r.matches.size());
        int to = Math.min(r.matches.size(), from + pageSize);
        JsonArray arr = new JsonArray();
        for (Match m : r.matches.subList(from, to)) {
            JsonObject j = new JsonObject();
            j.addProperty("x", m.x());
            j.addProperty("y", m.y());
            j.addProperty("z", m.z());
            j.addProperty("id", m.id());
            arr.add(j);
        }
        o.addProperty("offset", from);
        o.addProperty("returned", arr.size());
        o.add("matches", arr);
        o.addProperty("nextCursor", to < r.matches.size() ? r.id + ":" + to : null);
        return ToolResult.json(o);
    }

    // ---------------------------------------------------------------- biome / metadata

    private static JsonObject biome(Args args) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = Json.requireWorld(client);
        BlockPos at = client.player == null ? BlockPos.ORIGIN : client.player.getBlockPos();
        BlockPos pos = new BlockPos(args.has("x") ? args.requireInt("x") : at.getX(),
                args.has("y") ? args.requireInt("y") : at.getY(), args.has("z") ? args.requireInt("z") : at.getZ());
        JsonObject o = new JsonObject();
        o.addProperty("dimension", Json.dimension(world));
        o.add("pos", Json.pos(pos));
        boolean loaded = world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4);
        o.addProperty("chunkLoaded", loaded);
        if (!loaded) {
            o.addProperty("note", "Chunk is not loaded on the client; biome unavailable");
            return o;
        }
        var entry = world.getBiome(pos);
        var registry = world.getRegistryManager().getOrThrow(RegistryKeys.BIOME);
        o.addProperty("biome", entry.getIdAsString());
        o.addProperty("rawId", registry.getRawId(entry.value()));
        o.addProperty("temperature", entry.value().getTemperature());
        o.addProperty("hasPrecipitation", entry.value().hasPrecipitation());
        return o;
    }

    private static JsonObject metadata() {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = Json.requireWorld(client);
        ClientWorld.Properties props = world.getLevelProperties();
        JsonObject o = new JsonObject();
        o.addProperty("dimension", world.getRegistryKey().getValue().toString());
        o.addProperty("dimensionType", world.getDimensionEntry().getIdAsString());
        o.addProperty("difficulty", props.getDifficulty().getName());
        o.addProperty("difficultyLocked", props.isDifficultyLocked());
        o.addProperty("hardcore", props.isHardcore());
        o.addProperty("time", world.getTime());
        o.addProperty("timeOfDay", world.getTimeOfDay());
        o.addProperty("raining", world.isRaining());
        o.addProperty("thundering", world.isThundering());
        o.addProperty("bottomY", world.getBottomY());
        o.addProperty("topYInclusive", world.getTopYInclusive());
        o.addProperty("height", world.getHeight());
        o.addProperty("seaLevel", world.getSeaLevel());
        var spawn = world.getSpawnPoint();
        o.add("spawn", spawn == null ? null : Json.pos(spawn.getPos()));
        o.addProperty("debug", world.isDebugWorld());
        o.addProperty("flat", props.getVoidDarknessRange() == 1.0F);
        return o;
    }
}
