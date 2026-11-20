package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * The 'vanilla' option of targeted actions: set the player's yaw/pitch toward the target in the current tick
 * (plain setYaw/setPitch; the client sends it with this tick's movement packet).
 *
 * <p>The angle calculation follows SlimefunHelper's {@code RotationManager} / {@code RayCastCalculator}, simplified:
 * aim at the target box center if that ray (reach - 0.09178) hits the box, else at the box point closest to the
 * eye; yaw continues from the current yaw (no full-turn jumps); for blocks the angles are rounded to 0.1 degree
 * when the rounded ray still hits the block.
 */
public final class Rotations {
    private Rotations() {}

    public static JsonObject faceBox(ClientPlayerEntity p, Box box, double range, boolean quantize) {
        Vec3d eye = p.getEyePos();
        Vec3d dir = aimDirection(box, eye, range);
        float pitch = pitchOf(dir);
        float yaw = yawOf(dir);
        if (quantize) {
            float qp = Math.round(pitch * 10f) / 10f, qy = Math.round(yaw * 10f) / 10f;
            if (hits(box, eye, qp, qy, range)) {
                pitch = qp;
                yaw = qy;
            }
        }
        float oldYaw = p.getYaw();
        float newYaw = oldYaw + MathHelper.wrapDegrees(yaw - oldYaw);
        float newPitch = MathHelper.clamp(pitch, -90f, 90f);
        p.setYaw(newYaw);
        p.setPitch(newPitch);
        p.setHeadYaw(newYaw);
        JsonObject o = new JsonObject();
        o.addProperty("yaw", newYaw);
        o.addProperty("pitch", newPitch);
        o.addProperty("hitsTarget", hits(box, eye, newPitch, newYaw, range));
        return o;
    }

    private static Vec3d aimDirection(Box box, Vec3d eye, double range) {
        Vec3d center = box.getCenter().subtract(eye).normalize();
        double dist = Math.max(0.0, range - 0.09178);
        if (box.raycast(eye, eye.add(center.multiply(dist))).isPresent()) return center;
        Box s = box.expand(-1.0E-7);
        Vec3d closest = new Vec3d(MathHelper.clamp(eye.x, s.minX, s.maxX), MathHelper.clamp(eye.y, s.minY, s.maxY),
                MathHelper.clamp(eye.z, s.minZ, s.maxZ));
        Vec3d d = closest.subtract(eye);
        return d.lengthSquared() < 1.0E-12 ? center : d.normalize();
    }

    private static boolean hits(Box box, Vec3d eye, float pitch, float yaw, double range) {
        Vec3d dir = Vec3d.fromPolar(pitch, yaw).normalize();
        return box.raycast(eye, eye.add(dir.multiply(range))).isPresent();
    }

    private static float pitchOf(Vec3d dir) {
        return (float) Math.toDegrees(Math.asin(-dir.y));
    }

    private static float yawOf(Vec3d dir) {
        return (float) Math.toDegrees(Math.atan2(-dir.x, dir.z));
    }
}
