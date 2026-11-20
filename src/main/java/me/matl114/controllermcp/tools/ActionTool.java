package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Locale;
import java.util.UUID;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.control.MineController;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.mixin.MinecraftClientInvoker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

public final class ActionTool implements McpTool {
    private static final String[] TYPES = {
        "attack", "leftClick", "rightClick", "interactEntity", "interactBlock", "holdUse", "release"
    };

    @Override
    public String name() {
        return "action";
    }

    @Override
    public String description() {
        return "Mouse actions in the world (no GUI open). leftClick / rightClick: one vanilla left / right click on "
                + "the CURRENT crosshair target only (no target parameters; leftClick attacks, starts breaking or "
                + "swings, rightClick uses/places/interacts). attack: attack one entity ('uuid', default the crosshair "
                + "entity; respects attack cooldown); fails without sending anything if there is no such entity. "
                + "interactEntity: vanilla right-click interaction with one entity ('uuid', default the crosshair "
                + "entity), no item-use fallback. interactBlock: vanilla right-click on one block face ('x','y','z' "
                + "default the crosshair block; 'side' default the face toward the player; 'hitX/hitY/hitZ' default "
                + "the center of that face), no item-use fallback. 'vanilla' (default false) on attack/interactEntity/"
                + "interactBlock first turns the player toward the target in the same tick (servers check rotation "
                + "for placing and interacting); otherwise the rotation is left unchanged. The client does not check "
                + "reach. holdUse: keep the use key held (eat, draw bow, charge, repeated placing) for the REQUIRED "
                + "'durationMillis'. release: stop holdUse. Block mining is the separate 'mine' tool. Conflict rules: "
                + "every click type first cancels an active holdUse and aborts an active mine session (not when it "
                + "fails on its target); a new holdUse replaces the old one. holdUse also ends when a screen opens or "
                + "the world unloads.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("type", "Action", TYPES)
                .str("uuid", "attack/interactEntity: target entity UUID (default: the crosshair entity)")
                .integer("x", "interactBlock: block X (default: the crosshair block)")
                .integer("y", "interactBlock: block Y")
                .integer("z", "interactBlock: block Z")
                .enumStr("side", "interactBlock: clicked face (default: the face toward the player)",
                        "down", "up", "north", "south", "west", "east")
                .num("hitX", "interactBlock: hit point X (default: center of the 'side' face)")
                .num("hitY", "interactBlock: hit point Y")
                .num("hitZ", "interactBlock: hit point Z")
                .bool("vanilla", "attack/interactEntity/interactBlock: turn toward the target in this tick first "
                        + "(default false)")
                .integer("durationMillis", "holdUse: required hold duration (capped by maxHoldMillis)")
                .required("type")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String type = args.mode("type", null, TYPES);
        boolean targeted = type.equals("attack") || type.equals("interactEntity") || type.equals("interactBlock");
        boolean hasEntityArg = args.has("uuid");
        boolean hasBlockArg = args.has("x") || args.has("y") || args.has("z") || args.has("side")
                || args.has("hitX") || args.has("hitY") || args.has("hitZ");
        if ((type.equals("leftClick") || type.equals("rightClick")) && (hasEntityArg || hasBlockArg || args.has("vanilla"))) {
            throw new ToolException(type + " only uses the current crosshair target (no target or 'vanilla' "
                    + "parameters); use attack / interactEntity / interactBlock / mine for explicit targets");
        }
        if (hasEntityArg && !type.equals("attack") && !type.equals("interactEntity")) {
            throw new ToolException("'uuid' is only for attack and interactEntity");
        }
        if (hasBlockArg && !type.equals("interactBlock")) {
            throw new ToolException("x/y/z/side/hitX/hitY/hitZ are only for interactBlock (use mine to break blocks)");
        }
        if (args.has("vanilla") && !targeted) throw new ToolException("'vanilla' is only for attack/interactEntity/interactBlock");
        if ((args.has("x") || args.has("y") || args.has("z")) && !(args.has("x") && args.has("y") && args.has("z"))) {
            throw new ToolException("interactBlock: give all of x, y, z (or none for the crosshair block)");
        }
        if ((args.has("hitX") || args.has("hitY") || args.has("hitZ"))
                && !(args.has("hitX") && args.has("hitY") && args.has("hitZ"))) {
            throw new ToolException("interactBlock: give all of hitX, hitY, hitZ (or none for the face center)");
        }
        boolean vanilla = args.bool("vanilla", false);
        long max = ControllerMcpClient.config().maxHoldMillis;
        long duration = 0;
        if (type.equals("holdUse")) {
            Long d = args.lng("durationMillis");
            if (d == null) throw new ToolException("holdUse requires 'durationMillis'");
            if (d <= 0) throw new ToolException("'durationMillis' must be positive");
            duration = Math.min(d, max);
        }
        long holdFor = duration;
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            ControlState control = ControlState.get();
            JsonObject o = new JsonObject();
            o.addProperty("type", type);
            if (type.equals("release")) {
                o.addProperty("hadHold", control.activeHold() != null);
                control.releaseHold("released by request");
                o.add("hold", control.holdJson());
                return o;
            }
            ClientPlayerEntity player = Json.requirePlayer(client);
            if (client.interactionManager == null) throw new ToolException("No interaction manager");
            if (client.currentScreen != null) {
                throw new ToolException("A screen is open (" + client.currentScreen.getClass().getSimpleName()
                        + "); use the gui tool or close it first");
            }
            o.add("targetBefore", Json.hit(client.crosshairTarget, client.world));
            if (type.equals("holdUse")) {
                control.startHold(ControlState.Hold.USE, holdFor);
                if (holdFor < args.lng("durationMillis", holdFor)) {
                    o.addProperty("note", "durationMillis capped to maxHoldMillis=" + max);
                }
                o.add("hold", control.holdJson());
                return o;
            }

            // resolve explicit targets before any side effect
            Entity entity = null;
            EntityHitResult entityHit = null;
            BlockHitResult blockHit = null;
            if (type.equals("attack") || type.equals("interactEntity")) {
                entity = resolveEntity(client, args.string("uuid", null));
                entityHit = client.crosshairTarget instanceof EntityHitResult eh && eh.getEntity() == entity
                        ? eh
                        : new EntityHitResult(entity, entity.getBoundingBox().getCenter());
                o.add("entity", Json.entitySummary(entity));
                o.add("hitPos", Json.vec(entityHit.getPos()));
            } else if (type.equals("interactBlock")) {
                blockHit = resolveBlock(client, args);
                o.add("pos", Json.pos(blockHit.getBlockPos()));
                o.addProperty("side", blockHit.getSide().asString());
                o.add("hitPos", Json.vec(blockHit.getPos()));
                o.add("block", Json.blockState(client.world.getBlockState(blockHit.getBlockPos())));
            }
            if (targeted) {
                o.addProperty("vanilla", vanilla);
                if (vanilla) {
                    o.add("rotation", entity != null
                            ? Rotations.faceBox(player, entity.getBoundingBox(), player.getEntityInteractionRange(), false)
                            : Rotations.faceBox(player, new Box(blockHit.getBlockPos()), player.getBlockInteractionRange(), true));
                }
            }

            control.releaseHold("cancelled by " + type);
            if (MineController.get().isActive()) {
                o.add("abortedMine", MineController.get().abort("cancelled by " + type));
            }
            MinecraftClientInvoker inv = (MinecraftClientInvoker) client;
            switch (type) {
                case "leftClick" -> {
                    o.addProperty("blockBrokenInstantly", inv.controllermcp$doAttack());
                    o.addProperty("attackCooldown", client.attackCooldown);
                }
                case "rightClick" -> inv.controllermcp$doItemUse();
                case "attack" -> attack(client, player, entity, o);
                case "interactEntity" -> {
                    JsonArray tries = new JsonArray();
                    for (Hand hand : Hand.values()) {
                        ActionResult r = client.interactionManager.interactEntityAtLocation(player, entity, entityHit, hand);
                        if (!r.isAccepted()) r = client.interactionManager.interactEntity(player, entity, hand);
                        tries.add(handResult(hand, r));
                        if (r instanceof ActionResult.Success s) {
                            if (s.swingSource() == ActionResult.SwingSource.CLIENT) player.swingHand(hand);
                            break;
                        }
                    }
                    o.add("results", tries);
                }
                case "interactBlock" -> {
                    JsonArray tries = new JsonArray();
                    for (Hand hand : Hand.values()) {
                        ActionResult r = client.interactionManager.interactBlock(player, hand, blockHit);
                        tries.add(handResult(hand, r));
                        if (r instanceof ActionResult.Success s) {
                            if (s.swingSource() == ActionResult.SwingSource.CLIENT) player.swingHand(hand);
                            break;
                        }
                        if (r instanceof ActionResult.Fail) break;
                    }
                    o.add("results", tries);
                }
                default -> throw new ToolException("unreachable");
            }
            o.add("hold", control.holdJson());
            return o;
        }));
    }

    /** Vanilla doAttack's entity path for one entity: cooldown, riding and charge checks, attack, swing. */
    private static void attack(MinecraftClient client, ClientPlayerEntity player, Entity entity, JsonObject o) {
        ItemStack stack = player.getStackInHand(Hand.MAIN_HAND);
        String skipped = null;
        if (client.attackCooldown > 0) skipped = "attack cooldown active (" + client.attackCooldown + " ticks)";
        else if (player.isRiding()) skipped = "riding";
        else if (!stack.isItemEnabled(client.world.getEnabledFeatures())) skipped = "main-hand item disabled";
        else if (player.isBelowMinimumAttackCharge(stack, 0)) skipped = "below minimum attack charge";
        if (skipped == null) {
            client.interactionManager.attackEntity(player, entity);
            player.swingHand(Hand.MAIN_HAND);
        }
        o.addProperty("attacked", skipped == null);
        if (skipped != null) o.addProperty("note", "vanilla would not attack: " + skipped);
        o.addProperty("attackCooldown", client.attackCooldown);
    }

    private static Entity resolveEntity(MinecraftClient client, String uuid) {
        if (uuid == null) {
            if (client.crosshairTarget instanceof EntityHitResult eh
                    && client.crosshairTarget.getType() == HitResult.Type.ENTITY) {
                return eh.getEntity();
            }
            String t = client.crosshairTarget == null ? "NONE" : client.crosshairTarget.getType().name();
            throw new ToolException("No 'uuid' given and the crosshair target is " + t + ", not an entity; nothing was "
                    + "sent (use 'mine' to break blocks or 'leftClick' for a vanilla click)");
        }
        UUID id;
        try {
            id = UUID.fromString(uuid);
        } catch (IllegalArgumentException e) {
            throw new ToolException("'uuid' is not a UUID: " + uuid);
        }
        for (Entity e : client.world.getEntities()) {
            if (id.equals(e.getUuid())) {
                if (e == client.player) throw new ToolException("Cannot target the local player");
                return e;
            }
        }
        throw new ToolException("No loaded entity with uuid " + uuid + "; nothing was sent");
    }

    private static BlockHitResult resolveBlock(MinecraftClient client, Args args) {
        BlockHitResult crosshair = client.crosshairTarget instanceof BlockHitResult b
                && client.crosshairTarget.getType() == HitResult.Type.BLOCK ? b : null;
        BlockPos pos;
        if (args.has("x")) {
            pos = new BlockPos(args.requireInt("x"), args.requireInt("y"), args.requireInt("z"));
        } else {
            if (crosshair == null) {
                throw new ToolException("No x/y/z given and the crosshair is not on a block; nothing was sent");
            }
            pos = crosshair.getBlockPos();
        }
        Direction side;
        if (args.has("side")) {
            side = Direction.byId(args.mode("side", null, "down", "up", "north", "south", "west", "east"));
        } else {
            Vec3d eye = client.player.getEyePos();
            Vec3d c = Vec3d.ofCenter(pos);
            side = Direction.getFacing(eye.x - c.x, eye.y - c.y, eye.z - c.z);
        }
        Vec3d hit = args.has("hitX")
                ? new Vec3d(args.requireDbl("hitX"), args.requireDbl("hitY"), args.requireDbl("hitZ"))
                : Vec3d.ofCenter(pos).offset(side, 0.5);
        return new BlockHitResult(hit, side, pos, false);
    }

    private static JsonObject handResult(Hand hand, ActionResult r) {
        JsonObject j = new JsonObject();
        j.addProperty("hand", hand.name().toLowerCase(Locale.ROOT));
        j.addProperty("result", r.getClass().getSimpleName());
        j.addProperty("accepted", r.isAccepted());
        return j;
    }
}
