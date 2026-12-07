package dev.likeazusa2.mekanismarmory.common.sniper;

import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.network.SniperImpactPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperShotPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Common-side effects only: no particle spam, no damage, and no chunk loads. */
public final class SniperFeedback {
    private SniperFeedback() { }

    public static void release(ElectromagneticProjectile p, ServerPlayer shooter) {
        Vec3 from = p.position(), direction = p.getDeltaMovement().normalize();
        Vec3 end = GunCollision.traceBlocks(p.level(), from, from.add(direction.scale(SniperShotSpec.RANGE))).getLocation();
        SniperShotPayload message = new SniperShotPayload(p.getUUID(), shooter.getId(), shooter.getUUID(), p.getAmmoType(),
              p.level().getGameTime(), from, end, p.getDeltaMovement());
        // Include observers along the complete 256-block segment, even outside shooter entity tracking range.
        for (ServerPlayer observer : ((ServerLevel) p.level()).players()) {
            if (observer == shooter || distanceToSegment(observer.position(), from, end) <= 192 * 192) {
                PacketDistributor.sendToPlayer(observer, message);
            }
        }
    }

    public static SniperImpactPayload contact(ElectromagneticProjectile p, HitResult hit, int index,
          boolean accepted, boolean terminal) {
        Entity root = hit instanceof EntityHitResult e ? GunCollision.rootIdentity(e.getEntity()) : null;
        Vec3 normal = hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK
              ? Vec3.atLowerCornerOf(b.getDirection().getNormal()) : p.getDeltaMovement().normalize().scale(-1);
        return new SniperImpactPayload(p.getUUID(), p.getOwner() == null ? p.getUUID() : p.getOwner().getUUID(),
              p.getAmmoType(), p.level().getGameTime(), index, hit.getLocation(), normal,
              material((ServerLevel) p.level(), hit, root, accepted), root == null ? -1 : root.getId(), accepted, terminal);
    }

    public static void send(ElectromagneticProjectile p, HitResult hit, int index, boolean accepted, boolean terminal) {
        SniperImpactPayload payload = contact(p, hit, index, accepted, terminal);
        for (ServerPlayer observer : ((ServerLevel) p.level()).players()) {
            if (observer == p.getOwner() || observer.distanceToSqr(hit.getLocation()) <= 192 * 192) {
                PacketDistributor.sendToPlayer(observer, payload);
            }
        }
    }

    private static int material(ServerLevel level, HitResult hit, Entity root, boolean accepted) {
        if (hit.getType() == HitResult.Type.MISS) return 6; // End of range/unloaded boundary: no invented impact burst.
        if (root instanceof LivingEntity living) return !accepted && living.isBlocking() ? 5 : 3;
        if (hit instanceof BlockHitResult b && level.hasChunkAt(b.getBlockPos())) {
            var state = level.getBlockState(b.getBlockPos());
            if (!state.getFluidState().isEmpty()) return 4;
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)) return 2;
            SoundType sound = state.getSoundType();
            if (sound == SoundType.METAL || sound == SoundType.ANVIL || sound == SoundType.CHAIN
                  || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK) return 1;
        }
        return 0;
    }

    private static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 d = b.subtract(a);
        double t = d.lengthSqr() < 1E-8 ? 0 : Math.clamp(p.subtract(a).dot(d) / d.lengthSqr(), 0, 1);
        return p.distanceToSqr(a.add(d.scale(t)));
    }
}
