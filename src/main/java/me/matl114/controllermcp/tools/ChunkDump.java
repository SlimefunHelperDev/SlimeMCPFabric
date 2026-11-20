package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;
import me.matl114.controllermcp.mcp.ToolException;
import net.minecraft.SharedConstants;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

/**
 * world mode=chunk: the client's copy of one chunk, sections encoded exactly as in the level_chunk_with_light packet
 * (ChunkSection.toPacket: short non-empty block count, block-state paletted container, biome paletted container),
 * concatenated and zlib-deflated like the protocol's packet compression, base64. Client thread.
 */
final class ChunkDump {
    private ChunkDump() {}

    static JsonObject dump(ClientWorld world, int cx, int cz, List<Integer> ySections, boolean includeNbt) {
        JsonObject o = new JsonObject();
        o.addProperty("dimension", Json.dimension(world));
        o.addProperty("chunkX", cx);
        o.addProperty("chunkZ", cz);
        boolean loaded = world.getChunkManager().isChunkLoaded(cx, cz);
        o.addProperty("chunkLoaded", loaded);
        if (!loaded) {
            o.addProperty("note", "Chunk is not loaded on the client; nothing to return");
            return o;
        }
        WorldChunk chunk = world.getChunk(cx, cz);
        ChunkSection[] sections = chunk.getSectionArray();
        int bottom = chunk.getBottomSectionCoord();
        o.addProperty("minSectionY", bottom);
        o.addProperty("maxSectionY", bottom + sections.length - 1);
        List<Integer> ys = new ArrayList<>();
        if (ySections.isEmpty()) {
            for (int i = 0; i < sections.length; i++) ys.add(bottom + i);
        } else {
            for (int y : ySections) {
                if (y < bottom || y >= bottom + sections.length) {
                    throw new ToolException("Section Y " + y + " is outside this chunk (" + bottom + ".."
                            + (bottom + sections.length - 1) + ")");
                }
                if (!ys.contains(y)) ys.add(y);
            }
        }

        var biomeRegistry = world.getRegistryManager().getOrThrow(RegistryKeys.BIOME);
        PacketByteBuf buf = new PacketByteBuf(Unpooled.buffer());
        JsonArray index = new JsonArray();
        Map<Integer, String> states = new TreeMap<>();
        Map<Integer, String> biomes = new TreeMap<>();
        for (int y : ys) {
            ChunkSection s = sections[y - bottom];
            int start = buf.writerIndex();
            s.toPacket(buf);
            JsonObject e = new JsonObject();
            e.addProperty("y", y);
            e.addProperty("offset", start);
            e.addProperty("length", buf.writerIndex() - start);
            e.addProperty("empty", s.isEmpty());
            index.add(e);
            for (int by = 0; by < 16; by++) {
                for (int bz = 0; bz < 16; bz++) {
                    for (int bx = 0; bx < 16; bx++) {
                        BlockState st = s.getBlockState(bx, by, bz);
                        states.computeIfAbsent(Block.getRawIdFromState(st), k -> stateString(st));
                    }
                }
            }
            for (int qy = 0; qy < 4; qy++) {
                for (int qz = 0; qz < 4; qz++) {
                    for (int qx = 0; qx < 4; qx++) {
                        RegistryEntry<Biome> b = s.getBiome(qx, qy, qz);
                        biomes.computeIfAbsent(biomeRegistry.getRawId(b.value()), k -> b.getIdAsString());
                    }
                }
            }
        }
        byte[] raw = new byte[buf.readableBytes()];
        buf.getBytes(0, raw);
        buf.release();
        byte[] packed = deflate(raw);

        JsonObject protocol = new JsonObject();
        protocol.addProperty("name", SharedConstants.getGameVersion().name());
        protocol.addProperty("version", SharedConstants.getProtocolVersion());
        o.add("protocol", protocol);
        o.addProperty("format", "level_chunk_with_light section data (per section: short nonEmptyBlockCount, "
                + "block-state paletted container, biome paletted container), sections concatenated in 'sections' order");
        o.addProperty("compression", "zlib");
        o.addProperty("encoding", "base64");
        o.addProperty("uncompressedLength", raw.length);
        o.addProperty("compressedLength", packed.length);
        o.add("sections", index);
        o.addProperty("data", Base64.getEncoder().encodeToString(packed));
        JsonObject st = new JsonObject();
        states.forEach((k, v) -> st.addProperty(String.valueOf(k), v));
        o.add("blockStates", st);
        JsonObject bi = new JsonObject();
        biomes.forEach((k, v) -> bi.addProperty(String.valueOf(k), v));
        o.add("biomes", bi);

        JsonArray bes = new JsonArray();
        for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
            BlockPos p = e.getKey();
            if (!ys.contains(p.getY() >> 4)) continue;
            JsonObject b = Json.pos(p);
            b.addProperty("type", String.valueOf(Registries.BLOCK_ENTITY_TYPE.getId(e.getValue().getType())));
            if (includeNbt) {
                try {
                    b.addProperty("nbt", e.getValue().createNbtWithIdentifyingData(world.getRegistryManager()).toString());
                } catch (Throwable t) {
                    b.addProperty("nbtError", t.toString());
                }
            }
            bes.add(b);
        }
        o.add("blockEntities", bes);
        return o;
    }

    private static String stateString(BlockState st) {
        StringBuilder sb = new StringBuilder(Registries.BLOCK.getId(st.getBlock()).toString());
        if (!st.getEntries().isEmpty()) {
            sb.append('[');
            boolean first = true;
            for (var e : st.getEntries().entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(e.getKey().getName()).append('=').append(propertyValue(e.getKey(), e.getValue()));
            }
            sb.append(']');
        }
        return sb.toString();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String propertyValue(net.minecraft.state.property.Property p, Comparable v) {
        return p.name(v);
    }

    static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater();
        d.setInput(raw);
        d.finish();
        byte[] out = new byte[Math.max(64, raw.length / 2)];
        int n = 0;
        while (!d.finished()) {
            if (n == out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
            n += d.deflate(out, n, out.length - n);
        }
        d.end();
        return java.util.Arrays.copyOf(out, n);
    }
}
