package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import mekanism.common.registration.impl.SoundEventDeferredRegister;
import mekanism.common.registration.impl.SoundEventRegistryObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;

/** Native Mekanism sound holders work for both machine attributes and positional cues. */
public final class ArmorySounds {
    private static final SoundEventDeferredRegister EVENTS = new SoundEventDeferredRegister(MekanismArmory.MOD_ID);

    // SoundHandler only retains tile.* voices for position-based deduplication and stopTileSound.
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_PRECISION = EVENTS.register("tile.precision");
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_ASSEMBLER = EVENTS.register("tile.assembler");
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_FUSION = EVENTS.register("tile.fusion");
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_CORONA = EVENTS.register("tile.corona");
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_SYNTHESIS = EVENTS.register("tile.synthesis");
    public static final SoundEventRegistryObject<SoundEvent> MACHINE_CONDENSER = EVENTS.register("tile.condenser");
    public static final Cycle ELECTROLYSIS = new Cycle("electrolysis");
    public static final Cycle DISTILLATION = new Cycle("distillation");
    public static final Cycle ROTARY = new Cycle("rotary");

    public record Cycle(SoundEventRegistryObject<SoundEvent> start, SoundEventRegistryObject<SoundEvent> loop,
                        SoundEventRegistryObject<SoundEvent> stop) {
        private Cycle(String name) {
            this(EVENTS.register(name + ".start"), EVENTS.register("tile." + name), EVENTS.register(name + ".stop"));
        }
    }

    // One-shots stay outside the tile.* map so they cannot displace the running sound.
    public static final SoundEventRegistryObject<SoundEvent> FUSION_START = EVENTS.register("fusion.start");
    public static final SoundEventRegistryObject<SoundEvent> FUSION_STOP = EVENTS.register("fusion.stop");
    public static final SoundEventRegistryObject<SoundEvent> CORONA_START = EVENTS.register("corona.start");
    public static final SoundEventRegistryObject<SoundEvent> CORONA_STOP = EVENTS.register("corona.stop");
    public static final SoundEventRegistryObject<SoundEvent> SYNTHESIS_START = EVENTS.register("synthesis.start");
    public static final SoundEventRegistryObject<SoundEvent> SYNTHESIS_STOP = EVENTS.register("synthesis.stop");
    public static final SoundEventRegistryObject<SoundEvent> CONDENSER_START = EVENTS.register("condenser.start");
    public static final SoundEventRegistryObject<SoundEvent> CONDENSER_STOP = EVENTS.register("condenser.stop");
    public static final SoundEventRegistryObject<SoundEvent> LUNAR_START = EVENTS.register("lunar.start");
    public static final SoundEventRegistryObject<SoundEvent> LUNAR_HUM = EVENTS.register("lunar.hum");
    public static final SoundEventRegistryObject<SoundEvent> LUNAR_STOP = EVENTS.register("lunar.stop");
    public static final SoundEventRegistryObject<SoundEvent> RIFLE_MAG_OUT = EVENTS.register("rifle.mag_out");
    public static final SoundEventRegistryObject<SoundEvent> RIFLE_MAG_IN = EVENTS.register("rifle.mag_in");
    public static final SoundEventRegistryObject<SoundEvent> ACID_CONTACT = EVENTS.register("rifle.acid.contact");
    public static final SoundEventRegistryObject<SoundEvent> RIFLE_VENT = EVENTS.register("rifle.vent");
    public static final SoundEventRegistryObject<SoundEvent> RIFLE_SEAL = EVENTS.register("rifle.seal");
    public static final SoundEventRegistryObject<SoundEvent> WEAPON_EMPTY = EVENTS.register("weapon.empty");
    public static final SoundEventRegistryObject<SoundEvent> WEAPON_EMPTY_CANISTER = EVENTS.register("weapon.empty_canister");
    public static final SoundEventRegistryObject<SoundEvent> WEAPON_POWER_LOW = EVENTS.register("weapon.power_low");
    public static final SoundEventRegistryObject<SoundEvent> WEAPON_FEED = EVENTS.register("weapon.feed");
    public static final SoundEventRegistryObject<SoundEvent> SNIPER_MAG_OUT = EVENTS.register("sniper.mag_out");
    public static final SoundEventRegistryObject<SoundEvent> SNIPER_MAG_IN = EVENTS.register("sniper.mag_in");
    public static final SoundEventRegistryObject<SoundEvent> SNIPER_BOLT = EVENTS.register("sniper.bolt");
    public static final SoundEventRegistryObject<SoundEvent> PISTOL_MAG_OUT = EVENTS.register("pistol.mag_out");
    public static final SoundEventRegistryObject<SoundEvent> PISTOL_MAG_IN = EVENTS.register("pistol.mag_in");
    public static final SoundEventRegistryObject<SoundEvent> PISTOL_LOCK = EVENTS.register("pistol.lock");
    public static final SoundEventRegistryObject<SoundEvent> PISTOL_FIRE = EVENTS.register("pistol.fire");
    public static final SoundEventRegistryObject<SoundEvent> PISTOL_IMPACT = EVENTS.register("pistol.impact");
    public static final SoundEventRegistryObject<SoundEvent> QUANTUM_CHARGE = EVENTS.register("quantum.charge");
    public static final SoundEventRegistryObject<SoundEvent> QUANTUM_RELEASE = EVENTS.register("quantum.release");

    public static final SoundEventRegistryObject<SoundEvent> HORIZON_SCAN = EVENTS.register("horizon.scan");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_INTERFERENCE = EVENTS.register("horizon.interference");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_LOCK = EVENTS.register("horizon.lock");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_ENTER = EVENTS.register("horizon.enter");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_RETURN = EVENTS.register("horizon.return");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_LAND = EVENTS.register("horizon.land");
    public static final SoundEventRegistryObject<SoundEvent> HORIZON_AMBIENCE = EVENTS.register("horizon.ambience");
    public static final SoundEventRegistryObject<SoundEvent> OMEGA_FOLD_OUT = EVENTS.register("omega.fold_out");
    public static final SoundEventRegistryObject<SoundEvent> OMEGA_FOLD_IN = EVENTS.register("omega.fold_in");
    public static final SoundEventRegistryObject<SoundEvent> OMEGA_SHIELD_BREAK = EVENTS.register("omega.shield_break");
    public static final SoundEventRegistryObject<SoundEvent> OMEGA_ANCHOR = EVENTS.register("omega.anchor");
    public static final SoundEventRegistryObject<SoundEvent> EDGE_STRIKE = EVENTS.register("edge.strike");
    public static final SoundEventRegistryObject<SoundEvent> EDGE_FISSION = EVENTS.register("edge.fission");
    public static final SoundEventRegistryObject<SoundEvent> BUILDER_COMPLETE = EVENTS.register("builder.complete");

    public static final SoundEventRegistryObject<SoundEvent> QIO_WITHDRAW = EVENTS.register("qio.withdraw");
    public static final SoundEventRegistryObject<SoundEvent> QIO_DEPOSIT = EVENTS.register("qio.deposit");

    private ArmorySounds() {
    }

    /** One positional report from an authoritative action, audible to the operator and nearby players. */
    public static void play(ServerPlayer player, SoundEventRegistryObject<SoundEvent> event, float volume) {
        at(player.serverLevel(), player.position(), event, volume);
    }

    public static void at(ServerLevel level, Vec3 pos, SoundEventRegistryObject<SoundEvent> event, float volume) {
        level.playSound(null, pos.x, pos.y, pos.z, event.get(), SoundSource.PLAYERS, volume, 1F);
    }

    /** No world report or firing animation for a rejected trigger pull. */
    public static void warning(ServerPlayer player, SoundEventRegistryObject<SoundEvent> event) {
        if (player.connection != null) player.playNotifySound(event.get(), SoundSource.PLAYERS, .38F, 1F);
    }

    /** Suit alarms go only to the wearer. Avoid a second world event from the damage pipeline. */
    public static void alarm(LivingEntity wearer, SoundEventRegistryObject<SoundEvent> event) {
        if (wearer instanceof ServerPlayer player && player.connection != null) {
            player.playNotifySound(event.get(), SoundSource.PLAYERS, .53F, 1F);
        }
    }

    public static void register(IEventBus bus) {
        EVENTS.register(bus);
    }
}
