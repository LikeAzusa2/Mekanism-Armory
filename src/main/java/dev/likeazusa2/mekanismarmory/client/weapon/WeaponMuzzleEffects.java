package dev.likeazusa2.mekanismarmory.client.weapon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.GunBeamRenderer;
import dev.likeazusa2.mekanismarmory.client.gun.RifleShotEffects;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperProjectileRenderer;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperView;
import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Emission follows the exact animated barrel mesh, including the separate native hand projection. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class WeaponMuzzleEffects {
    private static final Map<Key, Sample> MUZZLES = new HashMap<>();
    private static final Map<UUID, Flash> FLASHES = new HashMap<>();
    private static final Map<Entity, Vec3> LAUNCHES = new WeakHashMap<>();
    private static final RenderType FLASH = RenderType.create("mekanismarmory_muzzle",
          DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 256, false, true,
          RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    private static ClientLevel world;
    private static Matrix4f worldView = new Matrix4f(), worldProjection = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static long frame;

    private WeaponMuzzleEffects() { }

    @SubscribeEvent
    public static void worldFrame(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (world != level) { clear(); world = level; }
        if (level == null) return;
        frame++;
        worldView = new Matrix4f(event.getModelViewMatrix());
        worldProjection = new Matrix4f(event.getProjectionMatrix());
        camera = event.getCamera().getPosition();
        MUZZLES.values().removeIf(sample -> frame - sample.frame > 2);
        FLASHES.values().removeIf(flash -> ticks() - flash.started > 1);
    }

    @SubscribeEvent
    public static void projectileJoined(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && (event.getEntity() instanceof GunProjectile
              || event.getEntity() instanceof ElectromagneticProjectile)) {
            LAUNCHES.put(event.getEntity(), event.getEntity().position());
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    public static void clear() {
        MUZZLES.clear(); FLASHES.clear(); LAUNCHES.clear(); world = null; frame = 0;
    }

    /** Called only after the accepted server shot has resolved to the exact shooter. */
    public static void rifleShot(UUID shooter, GunMode mode) {
        if (mode != null) {
            int color = switch (mode) {
                case LASER -> 0xFF7756;
                case RADIATION -> 0xC393FF;
                case ARMOR_PIERCING -> 0xBFFFF7;
                case EXPLOSIVE -> 0xFFBC72;
                case ACID -> 0xD5FF76;
                default -> 0xFFF1BB;
            };
            FLASHES.put(shooter, new Flash(WeaponMuzzle.Kind.RIFLE, color, ticks(), mode));
        }
    }

    public static void pistolShot(UUID shooter) {
        FLASHES.put(shooter, new Flash(WeaponMuzzle.Kind.PISTOL, 0x71FFEB, ticks(), null));
    }

    /** The pose already contains the current display, stock mount, recoil and animated barrel/fixed-part transform. */
    public static void render(UUID shooter, WeaponMuzzle.Kind kind, ItemDisplayContext context,
                              PoseStack pose, MultiBufferSource buffers) {
        if (shooter == null || world == null || world != Minecraft.getInstance().level) return;
        boolean first = context.firstPerson();
        if (!first && context != ItemDisplayContext.THIRD_PERSON_LEFT_HAND && context != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) return;
        var player = world.getPlayerByUUID(shooter);
        if (player == null || !holds(player.getMainHandItem().getItem(), kind)) return;
        Vec3 anchor = WeaponMuzzle.anchor(kind).add(.5, .5, .5);
        Matrix4f viewModel = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose());
        Vector3f eye = viewModel.transformPosition(vector(anchor));
        Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        Vec3 actual = projectedWorld(eye, projection, worldView, worldProjection, camera);
        actual = clipped(player, actual);
        MUZZLES.put(new Key(shooter, kind, first), new Sample(actual, eye, projection, frame));
        if (first && kind == WeaponMuzzle.Kind.RIFLE) {
            GunBeamRenderer.renderFirstPerson(shooter, pose, actual);
            RifleShotEffects.renderFirstPerson(shooter, pose, actual, buffers);
        }
        if (first && kind == WeaponMuzzle.Kind.SNIPER) {
            dev.likeazusa2.mekanismarmory.client.sniper.SniperShotEffects.renderFirstPerson(shooter, pose, actual);
            float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            for (Entity entity : LAUNCHES.keySet()) {
                if (!(entity instanceof ElectromagneticProjectile projectile)
                      || dev.likeazusa2.mekanismarmory.client.sniper.SniperShotEffects.ownsProjectile(projectile.getUUID())
                      || !renderWithHand(projectile, partial)) continue;
                Vec3 position = projectile.getPosition(partial).add(projectileOffset(projectile, kind, partial));
                Matrix4f matrix = projectileMatrix(position, pose);
                if (kind == WeaponMuzzle.Kind.SNIPER && projectile instanceof ElectromagneticProjectile round) {
                    SniperProjectileRenderer.renderFromMuzzle(round, partial, matrix, buffers);
                }
            }
        }
        Flash flash = FLASHES.get(shooter);
        if (flash == null || flash.kind != kind) return;
        double age = ticks() - flash.started;
        if (age < 0 || age >= 1) return;
        // Project a guarded emission point back into this exact item pass when the barrel intersects a wall.
        Vec3 start = worldToModel(actual, pose);
        Vec3 forward = new Vec3(0, 0, -.20);
        float alpha = (float) ((1 - age) * .8);
        VertexConsumer consumer = buffers.getBuffer(FLASH);
        if (flash.rifleMode != null) {
            rifleFlash(consumer, pose.last().pose(), start, flash.rifleMode, flash.rgb, alpha);
            return;
        }
        ribbon(consumer, pose.last().pose(), start, start.add(forward), new Vec3(.028, 0, 0), flash.rgb, alpha);
        ribbon(consumer, pose.last().pose(), start, start.add(forward), new Vec3(0, .028, 0), flash.rgb, alpha);
    }

    /** Resolve an observer's current third-person barrel, or the local view-model barrel from its native hand pass. */
    public static Vec3 worldOrigin(UUID shooter, WeaponMuzzle.Kind kind, Vec3 fallback) {
        if (world == null || world != Minecraft.getInstance().level) return fallback;
        var player = world.getPlayerByUUID(shooter);
        if (player == null || !holds(player.getMainHandItem().getItem(), kind)) return fallback;
        Sample sample = MUZZLES.get(new Key(shooter, kind, firstPerson(shooter)));
        if (sample == null || frame - sample.frame > 1) return fallback;
        Vec3 point = firstPerson(shooter) ? projectedWorld(sample.eye, sample.projection, worldView, worldProjection, camera) : sample.world;
        return clipped(player, point);
    }

    public static boolean firstPerson(UUID shooter) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getUUID().equals(shooter) && mc.getCameraEntity() == mc.player
              && mc.options.getCameraType().isFirstPerson() && !mc.options.hideGui;
    }

    /** Whether the native local rifle hand pass will draw; airborne shots fall back to world rendering after a switch. */
    public static boolean rifleHandPass(UUID shooter) {
        Minecraft mc = Minecraft.getInstance();
        return firstPerson(shooter) && mc.player != null && !mc.player.isSpectator() && !mc.player.isSleeping()
              && holds(mc.player.getMainHandItem().getItem(), WeaponMuzzle.Kind.RIFLE);
    }

    /** Snapshot visuals may use only this frame's real rifle barrel, never a cached hand matrix. */
    public static Vec3 currentRifleOrigin(UUID shooter, Vec3 fallback) {
        if (world == null || world != Minecraft.getInstance().level) return fallback;
        var player = world.getPlayerByUUID(shooter);
        Sample sample = MUZZLES.get(new Key(shooter, WeaponMuzzle.Kind.RIFLE, firstPerson(shooter)));
        return player != null && holds(player.getMainHandItem().getItem(), WeaponMuzzle.Kind.RIFLE)
              && sample != null && sample.frame == frame ? clipped(player, sample.world) : fallback;
    }

    /** Keep only the initial visual flight attached; gameplay and the rest of the trajectory remain server-owned. */
    public static Vec3 projectileOffset(Projectile projectile, WeaponMuzzle.Kind kind, float partial) {
        Vec3 launch = LAUNCHES.get(projectile);
        if (launch == null || projectile.getOwner() == null || projectile.tickCount > 4) return Vec3.ZERO;
        Vec3 position = projectile.getPosition(partial);
        double travelled = launch.distanceTo(position);
        double join = WeaponMuzzle.VISUAL_JOIN_DISTANCE;
        if (travelled >= join || launch.distanceToSqr(projectile.getOwner().getEyePosition()) > 16) return Vec3.ZERO;
        return worldOrigin(projectile.getOwner().getUUID(), kind, launch).subtract(launch).scale(1 - travelled / join);
    }

    public static double tailLength(Projectile projectile, float partial, double maximum) {
        Vec3 launch = LAUNCHES.get(projectile);
        return launch == null ? maximum : Math.min(maximum, launch.distanceTo(projectile.getPosition(partial)));
    }

    /** The hand is rendered after world entities: use its current recoil pose, not the previous frame's muzzle. */
    public static boolean renderWithHand(Projectile projectile, float partial) {
        Vec3 launch = LAUNCHES.get(projectile);
        var kind = projectile instanceof GunProjectile ? WeaponMuzzle.Kind.RIFLE : WeaponMuzzle.Kind.SNIPER;
        return launch != null && !projectile.isRemoved() && projectile.getOwner() instanceof Player owner
              && holds(owner.getMainHandItem().getItem(), kind)
              && (kind != WeaponMuzzle.Kind.SNIPER || SniperView.adsProgress(partial) < .999F)
              && firstPerson(owner.getUUID()) && projectile.tickCount <= 4
              && launch.distanceTo(projectile.getPosition(partial)) < WeaponMuzzle.VISUAL_JOIN_DISTANCE;
    }

    /** Convert a small world-sized projectile basis into this native hand pass without changing its apparent size. */
    private static Matrix4f projectileMatrix(Vec3 position, PoseStack pose) {
        Vec3 center = worldToModel(position, pose);
        Vec3 x = worldToModel(position.add(1, 0, 0), pose).subtract(center);
        Vec3 y = worldToModel(position.add(0, 1, 0), pose).subtract(center);
        Vec3 z = worldToModel(position.add(0, 0, 1), pose).subtract(center);
        Matrix4f basis = new Matrix4f((float) x.x, (float) x.y, (float) x.z, 0,
              (float) y.x, (float) y.y, (float) y.z, 0, (float) z.x, (float) z.y, (float) z.z, 0,
              (float) center.x, (float) center.y, (float) center.z, 1);
        return new Matrix4f(pose.last().pose()).mul(basis);
    }

    /** Preserve a world endpoint's screen projection while drawing inside the native hand FOV/pose. */
    public static Vec3 worldToModel(Vec3 point, PoseStack pose) {
        return Projection.toModel(point, camera, worldView, worldProjection,
              RenderSystem.getProjectionMatrix(), RenderSystem.getModelViewMatrix(), pose.last().pose());
    }

    /** Hand and world FOVs differ (especially through a scope); copying eye offsets directly would detach the effect. */
    public static Vec3 projectedWorld(Vector3f eyePoint, Matrix4f handProjection, Matrix4f view,
                                     Matrix4f projection, Vec3 cameraPosition) {
        return Projection.toWorld(eyePoint, handProjection, view, projection, cameraPosition);
    }

    /** Pure projection math can be checked without initializing the client renderer or an OpenGL context. */
    public static final class Projection {
        private Projection() { }
        public static Vec3 toWorld(Vector3f eyePoint, Matrix4f handProjection, Matrix4f view,
                                   Matrix4f projection, Vec3 cameraPosition) {
            Vector4f clip = new Vector4f(eyePoint, 1);
            handProjection.transform(clip);
            new Matrix4f(projection).mul(view).invert().transform(clip);
            return cameraPosition.add(clip.x / clip.w, clip.y / clip.w, clip.z / clip.w);
        }
        public static Vec3 toModel(Vec3 point, Vec3 cameraPosition, Matrix4f view, Matrix4f projection,
                                   Matrix4f handProjection, Matrix4f handView, Matrix4f model) {
            Vector4f clip = new Vector4f((float) (point.x - cameraPosition.x), (float) (point.y - cameraPosition.y),
                  (float) (point.z - cameraPosition.z), 1);
            new Matrix4f(projection).mul(view).transform(clip);
            new Matrix4f(handProjection).mul(handView).mul(model).invert().transform(clip);
            return new Vec3(clip.x / clip.w, clip.y / clip.w, clip.z / clip.w);
        }
    }

    private static Vec3 clipped(net.minecraft.world.entity.player.Player player, Vec3 point) {
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 eye = player.getEyePosition(partial);
        HitResult hit = GunCollision.traceBlocks(player.level(), eye, point);
        if (hit.getType() != HitResult.Type.MISS || hit.getLocation().distanceToSqr(point) > 1E-8) {
            return hit.getLocation().subtract(point.subtract(eye).normalize().scale(.002));
        }
        return point;
    }

    private static boolean holds(net.minecraft.world.item.Item item, WeaponMuzzle.Kind kind) {
        return switch (kind) {
            case RIFLE -> item instanceof MekaRifleItem;
            case SNIPER -> item instanceof MekaSniperItem;
            case PISTOL -> item instanceof dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
        };
    }
    private static double ticks() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? 0 : mc.level.getGameTime() + mc.getTimer().getGameTimeDeltaPartialTick(false);
    }
    private static Vector3f vector(Vec3 p) { return new Vector3f((float) p.x, (float) p.y, (float) p.z); }
    private static void ribbon(VertexConsumer consumer, Matrix4f matrix, Vec3 from, Vec3 to, Vec3 across, int rgb, float alpha) {
        for (Vec3 point : new Vec3[]{from.subtract(across), to.subtract(across), to.add(across), from.add(across)}) {
            consumer.addVertex(matrix, (float) point.x, (float) point.y, (float) point.z)
                  .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (alpha * 255));
        }
    }

    /** Six emission signatures share the exact guarded barrel point and this frame's item projection. */
    private static void rifleFlash(VertexConsumer out, Matrix4f matrix, Vec3 start, GunMode mode, int rgb, float alpha) {
        double length = switch (mode) { case EXPLOSIVE -> .32; case ARMOR_PIERCING -> .27; case NORMAL -> .22;
            case ACID -> .14; default -> .12; };
        double width = switch (mode) { case EXPLOSIVE -> .065; case NORMAL -> .042; case ACID -> .022; default -> .025; };
        Vec3 tip = start.add(0, 0, -length);
        int lobes = mode == GunMode.RADIATION || mode == GunMode.EXPLOSIVE ? 6 : 4;
        for (int i = 0; i < lobes; i++) {
            double angle = i * Math.PI * 2 / lobes;
            Vec3 spread = new Vec3(Math.cos(angle) * width, Math.sin(angle) * width, 0);
            flashVertex(out, matrix, start.add(spread.scale(.3)), rgb, alpha * .4F);
            flashVertex(out, matrix, start.add(spread).add(0, 0, -length * .3), rgb, alpha * .65F);
            flashVertex(out, matrix, tip, rgb, 0);
            flashVertex(out, matrix, start.subtract(spread).add(0, 0, -length * .3), rgb, alpha * .4F);
        }
        int core = mode == GunMode.ACID ? 0xE1F0B7 : 0xFFF9E5;
        ribbon(out, matrix, start, start.add(0, 0, -length * .48), new Vec3(width * .20, 0, 0), core, alpha);
        ribbon(out, matrix, start, start.add(0, 0, -length * .48), new Vec3(0, width * .20, 0), core, alpha);
        if (mode == GunMode.LASER || mode == GunMode.RADIATION || mode == GunMode.ARMOR_PIERCING) {
            double radius = width * 1.5;
            for (int i = 0; i < 12; i++) {
                double a = i * Math.PI / 6, b = (i + 1) * Math.PI / 6;
                for (double[] v : new double[][]{{a, .72}, {b, .72}, {b, 1}, {a, 1}}) {
                    flashVertex(out, matrix, start.add(Math.cos(v[0]) * radius * v[1],
                          Math.sin(v[0]) * radius * v[1], -.018), rgb, alpha * .5F);
                }
            }
        }
    }

    private static void flashVertex(VertexConsumer out, Matrix4f matrix, Vec3 p, int rgb, float alpha) {
        out.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z)
              .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (Math.clamp(alpha, 0, 1) * 255));
    }
    private record Key(UUID shooter, WeaponMuzzle.Kind kind, boolean first) { }
    private record Sample(Vec3 world, Vector3f eye, Matrix4f projection, long frame) { }
    private record Flash(WeaponMuzzle.Kind kind, int rgb, double started, GunMode rifleMode) { }
}
