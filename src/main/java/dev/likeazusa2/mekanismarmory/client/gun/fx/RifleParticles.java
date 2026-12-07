package dev.likeazusa2.mekanismarmory.client.gun.fx;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryRifleEffects;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Optional world ornaments only. All methods are called on the client thread. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class RifleParticles {
    public enum Kind {
        SPARK(ArmoryRifleEffects.SPARK), FLASH(ArmoryRifleEffects.FLASH),
        SMOKE(ArmoryRifleEffects.SMOKE), DUST(ArmoryRifleEffects.DUST),
        ACID_DROP(ArmoryRifleEffects.ACID_DROP), ACID_MIST(ArmoryRifleEffects.ACID_MIST),
        ACID_BUBBLE(ArmoryRifleEffects.ACID_BUBBLE), ENERGY(ArmoryRifleEffects.ENERGY);

        private final Supplier<SimpleParticleType> type;

        Kind(Supplier<SimpleParticleType> type) {
            this.type = type;
        }

        public SimpleParticleType type() {
            return type.get();
        }
    }

    private static final int MAX_LIVE = 1_024;
    private static final Set<Ornament> LIVE = new HashSet<>();
    private static ClientLevel world;
    private static long ticks;

    private RifleParticles() {
    }

    /** Returns whether a native particle was admitted. Scale is a size multiplier, velocity is blocks/tick. */
    public static boolean emit(ClientLevel level, Kind kind, Vec3 position, Vec3 velocity, int rgb, float scale) {
        if (level == null || kind == null || !finite(position) || !finite(velocity) || !Float.isFinite(scale) || scale <= 0) {
            return false;
        }
        if (Minecraft.getInstance().level != level) {
            return false;
        }
        syncWorld(level);
        Particle particle = Minecraft.getInstance().particleEngine.createParticle(kind.type(), position.x, position.y, position.z,
              velocity.x, velocity.y, velocity.z);
        if (!(particle instanceof Ornament ornament)) {
            return false;
        }
        ornament.configure(rgb, scale);
        return true;
    }

    public static void clear() {
        for (Ornament particle : Set.copyOf(LIVE)) {
            particle.remove();
        }
        LIVE.clear();
        world = null;
        ticks = 0;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        ClientLevel level = Minecraft.getInstance().level;
        syncWorld(level);
        ticks++;
        // Native reload and evicting particle queues can discard instances without invoking Particle.remove().
        for (Ornament particle : Set.copyOf(LIVE)) {
            if (!particle.isAlive() || ticks - particle.lastTick > 3) {
                particle.remove();
            }
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == world) {
            clear();
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    private static void syncWorld(ClientLevel level) {
        if (world != level) {
            clear();
            world = level;
        }
    }

    private static boolean finite(Vec3 value) {
        return value != null && Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    static final class Provider implements ParticleProvider<SimpleParticleType> {
        private final Kind kind;
        private final SpriteSet sprites;

        Provider(Kind kind, SpriteSet sprites) {
            this.kind = kind;
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType options, ClientLevel level, double x, double y, double z,
              double vx, double vy, double vz) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != level || !finite(new Vec3(x, y, z)) || !finite(new Vec3(vx, vy, vz))) {
                return null;
            }
            syncWorld(level);
            ParticleStatus setting = minecraft.options.particles().get();
            double range = setting == ParticleStatus.DECREASED ? 32 : 64;
            if (LIVE.size() >= MAX_LIVE || setting == ParticleStatus.MINIMAL
                  || minecraft.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > range * range
                  || (setting == ParticleStatus.DECREASED && level.random.nextBoolean())) {
                return null;
            }
            Ornament particle = new Ornament(kind, sprites, level, x, y, z, vx, vy, vz);
            LIVE.add(particle);
            return particle;
        }
    }

    private static final class Ornament extends TextureSheetParticle {
        private final Kind kind;
        private final SpriteSet sprites;
        private float baseSize;
        private long lastTick = ticks;
        private boolean impacted;

        private void configure(int rgb, float scale) {
            setColor(((rgb >> 16) & 255) / 255F, ((rgb >> 8) & 255) / 255F, (rgb & 255) / 255F);
            baseSize *= Mth.clamp(scale, 0.1F, 4F);
            updateAppearance();
        }

        private Ornament(Kind kind, SpriteSet sprites, ClientLevel level, double x, double y, double z, double vx, double vy, double vz) {
            super(level, x, y, z);
            this.kind = kind;
            this.sprites = sprites;
            setParticleSpeed(vx, vy, vz);
            setSize(0.025F, 0.025F);
            lifetime = switch (kind) {
                case SPARK -> 7 + random.nextInt(4);
                case FLASH -> 3;
                case SMOKE -> 22 + random.nextInt(10);
                case DUST -> 14 + random.nextInt(8);
                case ACID_DROP -> 24 + random.nextInt(10);
                case ACID_MIST -> 24 + random.nextInt(12);
                case ACID_BUBBLE -> 12 + random.nextInt(6);
                case ENERGY -> 8 + random.nextInt(5);
            };
            baseSize = switch (kind) {
                case SPARK -> 0.065F;
                case FLASH -> 0.16F;
                case SMOKE -> 0.12F;
                case DUST -> 0.09F;
                case ACID_DROP -> 0.055F;
                case ACID_MIST -> 0.13F;
                case ACID_BUBBLE -> 0.055F;
                case ENERGY -> 0.075F;
            };
            quadSize = baseSize;
            gravity = switch (kind) {
                case SPARK -> 0.5F;
                case ACID_DROP -> 0.85F;
                case DUST -> 0.08F;
                case SMOKE, ACID_MIST -> -0.025F;
                case ACID_BUBBLE -> -0.015F;
                default -> 0;
            };
            friction = kind == Kind.SPARK || kind == Kind.ACID_DROP ? 0.96F : 0.88F;
            hasPhysics = kind == Kind.SPARK || kind == Kind.ACID_DROP || kind == Kind.DUST;
            roll = kind == Kind.ACID_DROP || kind == Kind.ACID_BUBBLE ? 0 : random.nextFloat() * Mth.TWO_PI;
            oRoll = roll;
            updateAppearance();
        }

        @Override
        public void tick() {
            lastTick = ticks;
            double oldX = x, oldY = y, oldZ = z;
            double expectedX = xd, expectedY = yd - 0.04 * gravity, expectedZ = zd;
            super.tick();
            if (removed) {
                return;
            }
            boolean collision = hasPhysics && (Math.abs(x - oldX - expectedX) > 1.0E-5
                  || Math.abs(y - oldY - expectedY) > 1.0E-5 || Math.abs(z - oldZ - expectedZ) > 1.0E-5);
            if (kind == Kind.ACID_DROP && collision && !impacted) {
                // Reuse the same budgeted instance for a short surface splash, including wall/ceiling impacts.
                impacted = true;
                age = 0;
                lifetime = 8;
                gravity = 0;
                hasPhysics = false;
                setParticleSpeed(0, 0, 0);
            } else if (kind == Kind.SPARK && collision) {
                lifetime = Math.min(lifetime, age + 2);
                setParticleSpeed(0, 0, 0);
            }
            if (kind == Kind.ACID_DROP && !impacted && !level.getFluidState(net.minecraft.core.BlockPos.containing(x, y, z)).isEmpty()) {
                remove();
                return;
            }
            updateAppearance();
        }

        private void updateAppearance() {
            float progress = Mth.clamp((float) age / lifetime, 0, 1);
            float fade = 1 - progress;
            alpha = switch (kind) {
                case SMOKE -> 0.4F * Math.min(1, (age + 1) / 4F) * fade * fade;
                case ACID_MIST -> 0.32F * Math.min(1, (age + 1) / 4F) * fade * fade;
                case DUST -> 0.5F * fade;
                case ACID_DROP -> impacted ? 0.7F * fade : 0.9F;
                default -> fade;
            };
            quadSize = baseSize * switch (kind) {
                case SMOKE, ACID_MIST -> 0.6F + 1.8F * progress;
                case DUST -> 0.7F + progress;
                case ACID_DROP -> impacted ? 1.5F + 2 * progress : 1;
                case ACID_BUBBLE -> 0.6F + 0.6F * progress;
                default -> 1;
            };
            if (kind == Kind.ACID_DROP) {
                int frame = impacted ? 4 + Math.min(3, age / 2) : Math.min(3, age / 4);
                setSprite(sprites.get(frame, 7));
            } else {
                setSpriteFromAge(sprites);
            }
        }

        @Override
        public int getLightColor(float partialTick) {
            return kind == Kind.SPARK || kind == Kind.FLASH || kind == Kind.ENERGY ? 0xF000F0 : super.getLightColor(partialTick);
        }

        @Override
        public ParticleRenderType getRenderType() {
            return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        @Override
        public void remove() {
            super.remove();
            LIVE.remove(this);
        }
    }
}
