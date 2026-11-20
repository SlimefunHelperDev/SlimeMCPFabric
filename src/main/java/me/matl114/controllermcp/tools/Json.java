package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Map;
import me.matl114.controllermcp.mcp.ToolException;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.block.BlockState;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Shared JSON views of game objects. Call on the client thread. */
public final class Json {
    private Json() {}

    public static ClientWorld requireWorld(MinecraftClient client) {
        if (client.world == null) throw new ToolException("Not in a world (client.world is null)");
        return client.world;
    }

    public static ClientPlayerEntity requirePlayer(MinecraftClient client) {
        if (client.player == null) throw new ToolException("No local player (not in a world)");
        return client.player;
    }

    public static JsonObject vec(Vec3d v) {
        JsonObject o = new JsonObject();
        o.addProperty("x", v.x);
        o.addProperty("y", v.y);
        o.addProperty("z", v.z);
        return o;
    }

    public static JsonObject pos(BlockPos p) {
        JsonObject o = new JsonObject();
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        return o;
    }

    public static String dimension(ClientWorld world) {
        return world.getRegistryKey().getValue().toString();
    }

    public static JsonObject blockState(BlockState state) {
        JsonObject o = new JsonObject();
        o.addProperty("id", Registries.BLOCK.getId(state.getBlock()).toString());
        JsonObject props = new JsonObject();
        for (Map.Entry<Property<?>, Comparable<?>> e : state.getEntries().entrySet()) {
            props.addProperty(e.getKey().getName(), String.valueOf(e.getValue()));
        }
        o.add("properties", props);
        return o;
    }

    public static JsonObject item(ItemStack stack) {
        JsonObject o = new JsonObject();
        if (stack == null || stack.isEmpty()) {
            o.addProperty("empty", true);
            return o;
        }
        o.addProperty("id", Registries.ITEM.getId(stack.getItem()).toString());
        o.addProperty("count", stack.getCount());
        o.addProperty("name", stack.getName().getString());
        if (stack.isDamageable()) {
            o.addProperty("damage", stack.getDamage());
            o.addProperty("maxDamage", stack.getMaxDamage());
        }
        try {
            String components = stack.getComponentChanges().toString();
            if (!components.equals("{}")) o.addProperty("componentChanges", components);
        } catch (Throwable ignored) {
            // best effort
        }
        return o;
    }

    /** List/range view: strictly UUID, type, coordinates (plus numeric id for convenience). */
    public static JsonObject entitySummary(Entity e) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", e.getUuid().toString());
        o.addProperty("type", Registries.ENTITY_TYPE.getId(e.getType()).toString());
        Vec3d p = e.getEntityPos();
        o.addProperty("x", p.x);
        o.addProperty("y", p.y);
        o.addProperty("z", p.z);
        return o;
    }

    public static JsonObject entityDetail(Entity e) {
        JsonObject o = entitySummary(e);
        o.addProperty("networkId", e.getId());
        o.addProperty("name", e.getName().getString());
        if (e.getCustomName() != null) o.addProperty("customName", e.getCustomName().getString());
        o.add("blockPos", pos(e.getBlockPos()));
        o.add("velocity", vec(e.getVelocity()));
        o.addProperty("yaw", e.getYaw());
        o.addProperty("pitch", e.getPitch());
        o.addProperty("onGround", e.isOnGround());
        o.addProperty("sneaking", e.isSneaking());
        o.addProperty("sprinting", e.isSprinting());
        o.addProperty("onFire", e.isOnFire());
        o.addProperty("invisible", e.isInvisible());
        o.addProperty("glowing", e.isGlowing());
        o.addProperty("alive", e.isAlive());
        o.addProperty("width", e.getWidth());
        o.addProperty("height", e.getHeight());
        if (e.getVehicle() != null) o.addProperty("vehicle", e.getVehicle().getUuid().toString());
        if (!e.getPassengerList().isEmpty()) {
            JsonArray pass = new JsonArray();
            for (Entity p : e.getPassengerList()) pass.add(p.getUuid().toString());
            o.add("passengers", pass);
        }
        JsonArray tags = new JsonArray();
        for (String t : e.getCommandTags()) tags.add(t);
        if (!tags.isEmpty()) o.add("commandTags", tags);
        if (e instanceof LivingEntity le) {
            o.addProperty("health", le.getHealth());
            o.addProperty("maxHealth", le.getMaxHealth());
            o.addProperty("armor", le.getArmor());
            o.addProperty("usingItem", le.isUsingItem());
            JsonObject equipment = new JsonObject();
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                ItemStack s = le.getEquippedStack(slot);
                if (!s.isEmpty()) equipment.add(slot.asString(), item(s));
            }
            o.add("equipment", equipment);
            JsonArray effects = new JsonArray();
            for (StatusEffectInstance inst : le.getStatusEffects()) {
                JsonObject eff = new JsonObject();
                eff.addProperty("id", inst.getEffectType().getIdAsString());
                eff.addProperty("amplifier", inst.getAmplifier());
                eff.addProperty("duration", inst.getDuration());
                effects.add(eff);
            }
            o.add("effects", effects);
        }
        return o;
    }

    public static JsonObject hit(HitResult hit, ClientWorld world) {
        JsonObject o = new JsonObject();
        if (hit == null) {
            o.addProperty("type", "NONE");
            return o;
        }
        o.addProperty("type", hit.getType().name());
        o.add("pos", vec(hit.getPos()));
        if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
            o.add("blockPos", pos(b.getBlockPos()));
            o.addProperty("side", b.getSide().asString());
            if (world != null) o.add("block", blockState(world.getBlockState(b.getBlockPos())));
        } else if (hit instanceof EntityHitResult eh) {
            o.add("entity", entitySummary(eh.getEntity()));
        }
        return o;
    }
}
