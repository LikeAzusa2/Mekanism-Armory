package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import dev.likeazusa2.mekanismarmory.common.network.GunNetwork;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One material-aware impact message replaces vanilla arrow audio and server particle spam. */
public final class GunImpact {
    private GunImpact() {}

    public static void send(GunProjectile projectile, HitResult hit, boolean accepted) {
        if (!(projectile.level() instanceof ServerLevel level)) return;
        Entity owner = projectile.getOwner();
        UUID shooter = owner == null ? projectile.getUUID() : owner.getUUID();
        send(level, projectile.getShotId(), shooter, projectile.getMode(), hit,
              projectile.getDeltaMovement().normalize(), accepted, projectile.getBlastRadius());
    }

    public static void send(ServerLevel level, long id, UUID shooter, GunMode mode, HitResult hit, Vec3 direction,
          boolean accepted, float radius) {
        Entity target = hit instanceof EntityHitResult e ? e.getEntity() : null;
        Entity root = target == null ? null : GunCollision.root(target);
        Vec3 normal = hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK
              ? Vec3.atLowerCornerOf(b.getDirection().getNormal()) : direction.scale(-1).normalize();
        GunNetwork.sendImpact(level, id, shooter, mode, hit.getLocation(), normal, material(level, hit, root, accepted),
              root == null ? -1 : root.getId(), accepted, radius);
    }

    private static int material(ServerLevel level, HitResult hit, @Nullable Entity root, boolean accepted) {
        if (root instanceof LivingEntity living) return !accepted && living.isBlocking() ? 5 : 3;
        if (hit instanceof BlockHitResult block && level.hasChunkAt(block.getBlockPos())) {
            var state = level.getBlockState(block.getBlockPos());
            if (!state.getFluidState().isEmpty()) return 4;
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS) || state.is(BlockTags.MINEABLE_WITH_AXE)) return 2;
            SoundType sound = state.getSoundType();
            if (sound == SoundType.METAL || sound == SoundType.ANVIL || sound == SoundType.CHAIN
                  || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK) return 1;
        }
        return 0;
    }
}
