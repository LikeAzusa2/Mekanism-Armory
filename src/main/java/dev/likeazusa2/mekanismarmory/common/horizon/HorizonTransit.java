package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockData;
import dev.likeazusa2.mekanismarmory.common.multiblock.HorizonGate;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.likeazusa2.mekanismarmory.common.horizon.HorizonLanding.data;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class HorizonTransit {
    public static final ResourceKey<Level> LEVEL = ResourceKey.create(Registries.DIMENSION, MekanismArmory.id("beyond_the_horizon"));
    private static final TicketType<Integer> TICKET = TicketType.create("mekanismarmory_horizon", Integer::compareTo, 300);
    private static final ChunkPos STATION = new ChunkPos(0, 0);
    // Server thread only. Never serialise a permit or reuse it for another formation or player clone.
    private static final Map<ServerPlayer, HorizonTransit> ACTIVE = new IdentityHashMap<>();
    private HorizonGate offer, gate;
    private ItemStack[] armor;
    private int progress, elapsed, waiting, heartbeat, held, lastRequest = -100;
    private ServerLevel target;
    private Vec3 start, last;
    private BlockPos beacon;
    private boolean returning;
    private int lastMissing = -1;

    public static boolean inPassage(ServerPlayer p, ArmoryMultiblockData array) {
        var state = ACTIVE.get(p);
        return state != null && state.start != null && state.elapsed > 0 && state.gate.data == array && state.gate.level == p.serverLevel();
    }

    public static void offer(ServerPlayer p, HorizonGate gate) {
        if (!p.isAlive() || p.isSpectator() || p.level().dimension() == LEVEL || p.isPassenger() || !p.onGround()
              || gate.inside(p.getBoundingBox()) || !gate.data.isMaintenanceDeck(p.blockPosition().below())) return;
        Vec3 eye = p.getEyePosition();
        if (p.getLookAngle().dot(gate.center.subtract(eye).normalize()) < .96
              || !GunCollision.visibleContact(p, eye, gate.center)) return;
        var state = ACTIVE.computeIfAbsent(p, k -> new HorizonTransit());
        if (state.start == null && (state.offer == null || gate == state.gate || state.offer != state.gate
              && p.distanceToSqr(gate.center) < p.distanceToSqr(state.offer.center))) state.offer = gate;
    }

    public static int missing(ServerPlayer p) {
        int missing = 0;
        for (var slot : OmegaEnergy.ORDER) {
            var stack = p.getItemBySlot(slot);
            if (!(stack.getItem() instanceof OmegaArmorItem armor) || armor.getType().getSlot() != slot) {
                missing++;
                continue;
            }
            var energy = OmegaEnergy.energy(stack);
            if (energy == null || energy.getMaxEnergy() <= 0 || energy.getEnergy() < energy.getMaxEnergy() - energy.getMaxEnergy() / 5) missing++;
        }
        for (var kind : OmegaModule.Kind.values()) {
            var module = ArmoryOmegaModules.installed(p, kind);
            if (module == null || !module.isEnabled() || module.getInstalledCount() < kind.maxStackSize()) missing++;
        }
        return missing;
    }

    private boolean sameSuit(ServerPlayer p) {
        if (armor == null) return false;
        for (int i = 0; i < armor.length; i++) if (armor[i] != p.getItemBySlot(OmegaEnergy.ORDER.get(i))) return false;
        return true;
    }

    private void confirm(ServerPlayer p, HorizonGate candidate) {
        if (candidate == null || !candidate.open() || p.serverLevel() != candidate.level) {
            ACTIVE.remove(p);
            return;
        }
        int count = missing(p);
        if (gate != candidate || count != 0 || !sameSuit(p)) {
            gate = candidate;
            progress = 0;
            armor = null;
        }
        if (count == 0 && !p.isShiftKeyDown()) {
            if (armor == null) armor = OmegaEnergy.ORDER.stream().map(p::getItemBySlot).toArray(ItemStack[]::new);
            progress = 0;
        } else if (armor != null) progress++;
        if (progress > 0 || lastMissing != count || p.tickCount % 10 == 0) {
            new HorizonPacket("ready", progress, count == 0 ? -1 : count, gate.base).to(p);
            lastMissing = count;
        }
        if (progress < 30) return;
        target = p.server.getLevel(LEVEL);
        if (target == null || !HorizonLanding.safe(gate.level, p.blockPosition(), gate.base, p)) {
            message(p, "blocked");
            ACTIVE.remove(p);
            return;
        }
        HorizonLanding.saveOrigin(p, gate.base);
        target.getChunkSource().addRegionTicket(TICKET, STATION, 2, p.getId());
        start = last = p.position();
    }

    public static boolean pulling(ServerPlayer player) {
        var state = ACTIVE.get(player);
        return state != null && state.start != null;
    }

    private void enter(ServerPlayer p) {
        if (++waiting > 200 || !gate.open() || gate.level != p.serverLevel() || p.isPassenger()
              || !sameSuit(p) || missing(p) != 0 || p.distanceToSqr(last) > 9) {
            abort(p);
            return;
        }
        if (target.getChunkSource().getChunkNow(0, 0) == null) return;
        // Resolve the landing before entering the field and again at commit. Multiple simultaneous arrivals
        // are serialized on the server and each sees the previous player's occupied landing.
        BlockPos landing = null;
        if (elapsed == 0 || elapsed == 89) {
            try {
                landing = Outpost.ensure(target);
            } catch (IllegalStateException unavailable) {
                abort(p);
                return;
            }
            if (elapsed == 0) {
                send(p, "enter");
                p.playNotifySound(ArmorySounds.HORIZON_ENTER.get(), SoundSource.PLAYERS, .76f, 1);
            }
        }
        if (++elapsed < 90) {
            double fraction = Math.min(1, elapsed / 72.0);
            Vec3 step = start.lerp(gate.center.add(0, -.85, 0), fraction * fraction * (3 - 2 * fraction));
            if (gate.level.noCollision(p, p.getBoundingBox().move(step.subtract(p.position())))) {
                p.connection.teleport(step.x, step.y, step.z, p.getYRot(), p.getXRot());
                last = step;
            }
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
        } else if (new HorizonLanding(target, landing).move(p, true)) {
            award(p, "beyond_the_horizon");
            finish(p, true);
        } else abort(p);
    }

    private static boolean goHome(ServerPlayer p) {
        var landing = HorizonLanding.home(p);
        return landing != null && landing.move(p, false);
    }

    private void abort(ServerPlayer p) {
        if (start != null && p.isAlive() && p.serverLevel() == gate.level && !goHome(p)) {
            HorizonLanding.shelter(p, gate.base);
        }
        finish(p, false);
    }

    private void release(ServerPlayer p) {
        if (target != null) target.getChunkSource().removeRegionTicket(TICKET, STATION, 2, p.getId());
        ACTIVE.remove(p);
    }

    private void finish(ServerPlayer p, boolean success) {
        release(p);
        data(p).remove("pending");
        send(p, success ? "land" : "cancel");
        if (success) p.playNotifySound(ArmorySounds.HORIZON_LAND.get(), SoundSource.PLAYERS, .7f, 1);
        else {
            var sound = returning ? ArmorySounds.HORIZON_RETURN : ArmorySounds.HORIZON_ENTER;
            p.connection.send(new ClientboundStopSoundPacket(sound.get().getLocation(), SoundSource.PLAYERS));
            message(p, "blocked");
        }
    }

    private static void send(ServerPlayer p, String action) {
        new HorizonPacket(action, 0, 0, BlockPos.ZERO).to(p);
    }

    private static void message(ServerPlayer p, String key, Object... args) {
        p.displayClientMessage(Component.translatable("message.mekanismarmory.horizon." + key, args), true);
    }

    private static void award(ServerPlayer p, String id) {
        var advancement = p.server.getAdvancements().get(MekanismArmory.id("armory/" + id));
        if (advancement != null) p.getAdvancements().award(advancement, "reached");
    }

    private static boolean accessible(ServerPlayer p, BlockPos pos, boolean terminal) {
        if (!p.isAlive() || p.isSpectator() || p.level().dimension() != LEVEL || !p.canInteractWithBlock(pos, 0)
              || !p.level().hasChunkAt(pos)) return false;
        var block = p.level().getBlockState(pos);
        return terminal ? HorizonBlocks.isTerminal(block) : HorizonBlocks.isBeacon(block);
    }

    public static void terminal(ServerPlayer p, BlockPos pos) {
        if (accessible(p, pos, true)) {
            new dev.likeazusa2.mekanismarmory.common.codex.CodexProgress(p).discover("ch6_outpost");
            new HorizonPacket("terminal", data(p).getBoolean("archive") ? 1 : 0, 0, pos).to(p);
        }
    }

    public static void request(ServerPlayer p, String action, BlockPos pos) {
        if (p.level().dimension() != LEVEL || !p.isAlive() || p.isSpectator()) return;
        var state = ACTIVE.computeIfAbsent(p, k -> new HorizonTransit());
        if (state.returning || state.start != null) return;
        if ("stop".equals(action)) {
            state.held = 0;
        } else if ("hold".equals(action)) {
            if (state.heartbeat == p.tickCount) return;
            state.heartbeat = p.tickCount;
            if (data(p).getLong("cooldown") > p.server.overworld().getGameTime()) {
                if (p.tickCount % 20 < 5) message(p, "cooldown");
            } else if (state.held == 0) state.held = 1;
        } else if (p.tickCount - state.lastRequest >= 5 && accessible(p, pos, true)) {
            state.lastRequest = p.tickCount;
            var tag = data(p);
            if ("read".equals(action)) {
                new dev.likeazusa2.mekanismarmory.common.codex.CodexProgress(p).signal(5);
                dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(p, "ch6_signal");
                if (!tag.getBoolean("archive")) {
                    tag.putBoolean("archive", true);
                    award(p, "silent_ring");
                }
                ItemStack fragment = HorizonBlocks.fragment();
                if (p.getInventory().contains(fragment)) return;
                long now = p.server.overworld().getGameTime();
                if (now < tag.getLong("restore")) message(p, "cooldown");
                else if (p.getInventory().add(fragment)) tag.putLong("restore", now + 1200);
                else message(p, "inventory");
            } else if ("coords".equals(action)) {
                if (tag.contains("position")) message(p, "coords", tag.getString("source"), BlockPos.of(tag.getLong("position")).toShortString());
                else message(p, "spawn");
            }
        }
    }

    private static boolean onPad(ServerPlayer p, BlockPos pos) {
        return accessible(p, pos, false) && Math.abs(p.getX() - pos.getX() - .5) <= 1.5
              && Math.abs(p.getZ() - pos.getZ() - .5) <= 1.5 && Math.abs(p.getY() - pos.getY()) <= 1.1 && p.onGround();
    }

    public static void beacon(ServerPlayer p, BlockPos pos) {
        if (!onPad(p, pos)) {
            message(p, "platform");
            return;
        }
        var state = ACTIVE.computeIfAbsent(p, k -> new HorizonTransit());
        new dev.likeazusa2.mekanismarmory.common.codex.CodexProgress(p).discover("ch6_outpost");
        if (!state.returning && state.start == null) state.beginReturn(p, pos.immutable());
    }

    private void beginReturn(ServerPlayer p, BlockPos pos) {
        returning = true;
        beacon = pos;
        held = 0;
        elapsed = 0;
        send(p, "return");
        p.playNotifySound(ArmorySounds.HORIZON_RETURN.get(), SoundSource.PLAYERS, .76f, 1);
    }

    private void back(ServerPlayer p) {
        if (beacon != null && !onPad(p, beacon)) {
            abort(p);
        } else if (++elapsed >= 40) {
            boolean success = goHome(p);
            if (success) dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(p, "ch6_outpost");
            if (!success && p.level().dimension() == LEVEL) shelterAtStation(p);
            if (success && beacon == null) data(p).putLong("cooldown", p.server.overworld().getGameTime() + 600);
            finish(p, success);
        }
    }

    private static void rescue(ServerPlayer p) {
        var state = ACTIVE.get(p);
        if (state != null) state.release(p);
        message(p, "rescue");
        if (!goHome(p) && p.level().dimension() == LEVEL) shelterAtStation(p);
        send(p, "land");
    }

    private static void shelterAtStation(ServerPlayer p) {
        p.setAirSupply(p.getMaxAirSupply());
        try {
            if (new HorizonLanding(p.serverLevel(), Outpost.ensure(p.serverLevel())).move(p, true)) return;
        } catch (IllegalStateException blocked) {
            // The world border or a later build may cover the entire station.
        }
        HorizonLanding.shelter(p, p.blockPosition());
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        for (var p : event.getServer().getPlayerList().getPlayers()) {
            var state = ACTIVE.get(p);
            if (!p.isAlive() || p.hasDisconnected()) {
                if (state != null) {
                    if (state.start != null && !p.hasDisconnected()) state.finish(p, false);
                    else state.release(p);
                }
            } else if (p.level().dimension() == LEVEL && !p.isSpectator() && p.getY() < p.level().getMinBuildHeight() + 2) {
                rescue(p);
            } else if (state != null) {
                HorizonGate candidate = state.offer;
                state.offer = null;
                if (state.start != null) state.enter(p);
                else if (p.level().dimension() != LEVEL) state.confirm(p, candidate);
                else if (state.returning) state.back(p);
                else if (state.held > 0) {
                    if (p.tickCount - state.heartbeat > 9) state.held = 0;
                    else {
                        if (state.held % 3 == 1) new HorizonPacket("recall", state.held, 0, BlockPos.ZERO).to(p);
                        if (state.held++ >= 60) state.beginReturn(p, null);
                    }
                }
            }
        }
    }

    private static void hint(ServerPlayer p) {
        p.sendSystemMessage(Component.translatable("message.mekanismarmory.horizon.hint", Component.keybind("key.mekanismarmory.horizon_recall")));
    }

    @SubscribeEvent
    public static void changed(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getTo() == LEVEL) hint(p);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            if (data(p).getBoolean("pending")) {
                if (p.level().dimension() == LEVEL) award(p, "beyond_the_horizon");
                else if (!goHome(p)) HorizonLanding.shelter(p, p.blockPosition());
                data(p).remove("pending");
            }
            if (p.level().dimension() == LEVEL) hint(p);
        }
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer old) {
            var state = ACTIVE.get(old);
            if (state != null) state.release(old);
        }
        if (event.isWasDeath() && event.getEntity() instanceof ServerPlayer p) data(p).remove("pending");
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            var state = ACTIVE.get(p);
            if (state != null) state.release(p);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        ACTIVE.clear();
    }
}
