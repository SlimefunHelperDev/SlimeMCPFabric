package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;

public final class PlayerTool implements McpTool {
    @Override
    public String name() {
        return "player";
    }

    @Override
    public String description() {
        return "Local player state. mode=info: health, food, xp, game mode, dimension, position, flags; "
                + "mode=inventory: all inventory slots (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand) and the "
                + "selected hotbar slot; mode=pose: position, block position, yaw/pitch, velocity; mode=target: "
                + "the crosshairTarget (block/entity/miss); mode=screen: the open Screen and its data (container "
                + "slots for inventory screens); mode=all: everything. Returns inWorld=false when there is no player.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("mode", "Which part to return (default all)", "info", "inventory", "pose", "target", "screen", "all")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String mode = args.mode("mode", "all", "info", "inventory", "pose", "target", "screen", "all");
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            JsonObject o = new JsonObject();
            ClientPlayerEntity p = client.player;
            boolean inWorld = p != null && client.world != null;
            o.addProperty("inWorld", inWorld);
            boolean all = mode.equals("all");
            if (all || mode.equals("screen")) {
                o.add("screen", GuiTool.describeScreen(client, false));
            }
            if (!inWorld) {
                if (!mode.equals("screen")) o.addProperty("note", "No player: the client is not in a world");
                return o;
            }
            if (all || mode.equals("info")) o.add("info", info(client, p));
            if (all || mode.equals("pose")) o.add("pose", pose(p));
            if (all || mode.equals("target")) o.add("target", Json.hit(client.crosshairTarget, client.world));
            if (all || mode.equals("inventory")) o.add("inventory", inventory(p));
            if (all) {
                JsonObject control = new JsonObject();
                control.add("input", ControlState.get().movementJson());
                control.add("hold", ControlState.get().holdJson());
                o.add("control", control);
            }
            return o;
        }));
    }

    private static JsonObject info(MinecraftClient client, ClientPlayerEntity p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.getName().getString());
        o.addProperty("uuid", p.getUuid().toString());
        o.addProperty("dimension", Json.dimension(client.world));
        o.addProperty("health", p.getHealth());
        o.addProperty("maxHealth", p.getMaxHealth());
        o.addProperty("absorption", p.getAbsorptionAmount());
        o.addProperty("armor", p.getArmor());
        o.addProperty("food", p.getHungerManager().getFoodLevel());
        o.addProperty("saturation", p.getHungerManager().getSaturationLevel());
        o.addProperty("xpLevel", p.experienceLevel);
        o.addProperty("xpProgress", p.experienceProgress);
        o.addProperty("air", p.getAir());
        if (client.interactionManager != null) {
            o.addProperty("gameMode", client.interactionManager.getCurrentGameMode().asString());
        }
        o.addProperty("onGround", p.isOnGround());
        o.addProperty("sneaking", p.isSneaking());
        o.addProperty("sprinting", p.isSprinting());
        o.addProperty("swimming", p.isSwimming());
        o.addProperty("gliding", p.isGliding());
        o.addProperty("flying", p.getAbilities().flying);
        o.addProperty("usingItem", p.isUsingItem());
        o.addProperty("dead", p.isDead());
        o.add("position", Json.vec(p.getEntityPos()));
        o.add("mainHand", Json.item(p.getMainHandStack()));
        o.add("offHand", Json.item(p.getOffHandStack()));
        return o;
    }

    static JsonObject pose(ClientPlayerEntity p) {
        JsonObject o = new JsonObject();
        o.add("position", Json.vec(p.getEntityPos()));
        o.add("blockPos", Json.pos(p.getBlockPos()));
        o.addProperty("yaw", p.getYaw());
        o.addProperty("pitch", p.getPitch());
        o.addProperty("headYaw", p.getHeadYaw());
        o.addProperty("facing", p.getHorizontalFacing().asString());
        o.add("velocity", Json.vec(p.getVelocity()));
        o.addProperty("eyeY", p.getEyeY());
        return o;
    }

    private static JsonObject inventory(ClientPlayerEntity p) {
        PlayerInventory inv = p.getInventory();
        JsonObject o = new JsonObject();
        o.addProperty("selectedSlot", inv.getSelectedSlot());
        o.addProperty("size", inv.size());
        JsonArray slots = new JsonArray();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) continue;
            JsonObject j = Json.item(s);
            j.addProperty("slot", i);
            slots.add(j);
        }
        o.add("nonEmptySlots", slots);
        o.add("cursorStack", Json.item(p.currentScreenHandler.getCursorStack()));
        return o;
    }
}
