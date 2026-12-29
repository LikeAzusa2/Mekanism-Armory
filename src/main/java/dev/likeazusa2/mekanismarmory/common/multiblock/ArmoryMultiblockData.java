package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryChemicals;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.chemical.attribute.ChemicalAttributeValidator;
import mekanism.common.capabilities.chemical.VariableCapacityChemicalTank;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.capabilities.energy.VariableCapacityEnergyContainer;
import mekanism.common.inventory.container.sync.dynamic.ContainerSync;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.util.CableUtils;
import mekanism.common.util.ChemicalUtil;
import mekanism.common.util.WorldUtils;
import mekanism.generators.common.registries.GeneratorsChemicals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

public final class ArmoryMultiblockData extends MultiblockData {
    public static final long FUSION_BASE = 250_000_000L, FUSION_BOOST = 1_000_000_000L;
    public static final long SYNTHESIS_ENERGY = 40_000_000L, CONDENSER_ENERGY = 50_000_000L, IGNITION_ENERGY = 10_000_000L;
    public static final int LUNAR_TICKS = 60, LUNAR_MAX_PARALLEL = 100;
    public static final int CORONA_IGNITION_TICKS = 100;
    public static final long CORONA_IGNITION_ENERGY = 100_000_000L;
    public static final long CORONA_RATE = 200_000_000_000L, CORONA_YIELD = 6 * CORONA_RATE;
    // A paid unit is exactly one legacy condenser tick (5 mB, 50 mB, 50 MJ), including in old saves.
    static final int UNITS_PER_MB = 200;
    public static final long DARK_MATTER_ENERGY = CONDENSER_ENERGY * UNITS_PER_MB;
    public final MegastructureKind kind;
    @ContainerSync public IChemicalTank inputTank;
    @ContainerSync public IChemicalTank secondaryTank;
    @ContainerSync public IChemicalTank outputTank;
    @ContainerSync public BasicEnergyContainer energy;
    @ContainerSync public long progress, catalystTicks, lastEnergy, lastProduced;
    @ContainerSync public int ignitionTicks, status;
    @ContainerSync public boolean enabled = true;
    @ContainerSync public boolean muted;
    @ContainerSync public boolean lunar;
    @ContainerSync public int lunarParallel;
    // Derived on each formation, never restored from a cache after a coil is removed.
    @ContainerSync long focusCoils;
    @ContainerSync public BasicEnergyContainer ignitionEnergy;
    @ContainerSync public long generationRemaining, lastExported;
    private boolean controllerChanged;
    net.minecraft.core.BlockPos shellMaster;
    public boolean rotated;
    private IndustrialFieldHazard hazard;
    private HorizonGate gate;
    private boolean stableHorizon;
    private boolean paidFullBatch;
    // A one-tick output pulse may fall between two observation samples.
    private long lastOutput = Long.MIN_VALUE;
    public boolean recentOutput(long tick) { return lastOutput >= tick - 10 && lastOutput <= tick; }
    private final List<EnergyOutputTarget> energyTargets = new ArrayList<>();
    private final List<CapabilityOutputTarget<IChemicalHandler>> chemicalTargets = new ArrayList<>();

    public enum Status { IDLE, RUNNING, IGNITING, NO_FUEL, NO_POWER, OUTPUT_FULL, DISABLED }

    private static final int LUNAR_VOLUME = (2 * LunarArray.RADIUS + 1) * (2 * LunarArray.RADIUS + 1) * LunarArray.HEIGHT;

    private long tankCapacity() {
        return (lunar ? LUNAR_VOLUME : kind.sizeX * kind.sizeY * kind.sizeZ) * 1_000_000L;
    }

    public ArmoryMultiblockData(ArmoryMultiblockTile tile, MegastructureKind kind) {
        super(tile); this.kind = kind;
        boolean corona = kind == MegastructureKind.CORONA;
        inputTank = VariableCapacityChemicalTank.input(this, this::tankCapacity,
              stack -> corona ? stack.is(ArmoryChemicals.DARK_MATTER) : kind == MegastructureKind.FUSION ? stack.is(GeneratorsChemicals.DEUTERIUM)
                    : kind == MegastructureKind.SYNTHESIS ? stack.is(MekanismChemicals.HYDROGEN) : stack.is(MekanismChemicals.ANTIMATTER),
              ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        secondaryTank = VariableCapacityChemicalTank.input(this, () -> corona || kind == MegastructureKind.SYNTHESIS ? 0 : tankCapacity(),
              stack -> kind == MegastructureKind.FUSION ? stack.is(GeneratorsChemicals.TRITIUM)
                    : kind == MegastructureKind.CONDENSER && stack.is(MekanismChemicals.LITHIUM), ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        outputTank = kind == MegastructureKind.FUSION
              ? VariableCapacityChemicalTank.input(this, this::tankCapacity, stack -> stack.is(MekanismChemicals.ANTIMATTER), this)
              : VariableCapacityChemicalTank.output(this, () -> corona ? 0 : tankCapacity(),
                    stack -> !corona && (kind == MegastructureKind.CONDENSER ? stack.is(ArmoryChemicals.DARK_MATTER) : stack.is(MekanismChemicals.ANTIMATTER)), this);
        chemicalTanks.add(inputTank);
        if (!corona) {
            chemicalTanks.add(secondaryTank);
            chemicalTanks.add(outputTank);
        }
        energy = corona ? new CoronaOutput(tile, this) : VariableCapacityEnergyContainer.create(() -> lunar ? LUNAR_VOLUME * 1_000_000_000L : kind.energyCapacity,
              type -> isFormed(), type -> isFormed(), this);
        energyContainers.add(energy);
        // Only the generator saves a second container. The menu sync schema is shared by all families.
        ignitionEnergy = corona ? new BasicEnergyContainer(CORONA_IGNITION_TICKS * CORONA_IGNITION_ENERGY,
              BasicEnergyContainer.internalOnly, type -> isFormed(), this) {
            @Override protected long getInsertRate(AutomationType type) {
                return Math.max(0, getNeeded() - ignitionTicks * CORONA_IGNITION_ENERGY);
            }
        } : BasicEnergyContainer.input(0, null);
        if (corona) energyContainers.add(ignitionEnergy);
    }

    @Override public boolean tick(Level world) {
        boolean packet = super.tick(world);
        if (world.isClientSide || !isFormed()) return packet;
        int oldStatus = status; long oldEnergy = lastEnergy, oldProduced = lastProduced;
        lastEnergy = 0; lastProduced = 0;
        paidFullBatch = false;
        if (!enabled) state(Status.DISABLED);
        else switch (kind) {
            case FUSION -> fusion();
            case SYNTHESIS -> synthesize();
            case CONDENSER -> condense();
            case CORONA -> generateCorona();
        }
        if (lastEnergy > 0 || lastProduced > 0) lastOutput = world.getGameTime();
        if (lunar && world instanceof ServerLevel level) {
            if (gate == null) gate = new HorizonGate(this, level);
            gate.update(paidFullBatch);
            if (stableHorizon != gate.open()) {
                stableHorizon = gate.open();
                packet = true;
            }
        }
        if (kind == MegastructureKind.CORONA) {
            CoronaOutput output = (CoronaOutput) energy;
            output.beginTick(world.getGameTime());
            if (!output.isEmpty() && !energyTargets.isEmpty()) {
                output.emit(getActiveOutputs(energyTargets));
            }
        } else if (kind == MegastructureKind.FUSION && ignitionTicks == 200) {
            CableUtils.emit(getActiveOutputs(energyTargets), energy, FUSION_BOOST);
        } else if (kind != MegastructureKind.FUSION && !outputTank.isEmpty()) {
            ChemicalUtil.emit(getActiveOutputs(chemicalTargets), outputTank);
        }
        if (world instanceof ServerLevel level && operating() && !locations.isEmpty()
              && (kind != MegastructureKind.CORONA || lastEnergy > 0)) {
            if (hazard == null) hazard = new IndustrialFieldHazard(this);
            hazard.tick(level, kind == MegastructureKind.SYNTHESIS ? -lastEnergy : 0);
        }
        // Also sync an idle controller when the menu was opened on a different shell block.
        packet |= controllerChanged;
        controllerChanged = false;
        // Lunar rounding varies power by one paid unit. Open menus already sync the exact figure.
        return packet || oldStatus != status || !lunar && kind != MegastructureKind.CORONA && oldEnergy != lastEnergy || oldProduced != lastProduced
              || (lastEnergy != 0 && world.getGameTime() % 5 == 0);
    }

    private void generateCorona() {
        if (generationRemaining == 0 && inputTank.isEmpty()) { state(Status.NO_FUEL); return; }
        if (ignitionTicks < CORONA_IGNITION_TICKS) {
            if (ignitionEnergy.getEnergy() < CORONA_IGNITION_ENERGY) { state(Status.NO_POWER); return; }
            ignitionEnergy.extract(CORONA_IGNITION_ENERGY, Action.EXECUTE, AutomationType.INTERNAL);
            ignitionTicks++;
            lastEnergy = -CORONA_IGNITION_ENERGY;
            state(Status.IGNITING);
            markDirty();
            return;
        }
        if (energy.getNeeded() == 0) { state(Status.OUTPUT_FULL); return; }
        // Convert exactly one millibucket to a paid balance, even if the load accepts a single joule.
        if (generationRemaining == 0) {
            inputTank.shrinkStack(1, Action.EXECUTE);
            generationRemaining = CORONA_YIELD;
        }
        long offered = Math.min(generationRemaining, CORONA_RATE);
        lastEnergy = offered - energy.insert(offered, Action.EXECUTE, AutomationType.INTERNAL);
        generationRemaining -= lastEnergy;
        state(Status.RUNNING);
        markDirty();
    }

    public void coolDown() {
        if (kind == MegastructureKind.CORONA && isFormed() && !enabled && ignitionTicks != 0) {
            ignitionTicks = 0;
            controllerChanged = true;
            markDirty();
        }
    }

    private void fusion() {
        if (inputTank.getStored() < 50 || secondaryTank.getStored() < 50) { state(Status.NO_FUEL); return; }
        if (ignitionTicks < 200) {
            if (energy.getEnergy() < IGNITION_ENERGY) { state(Status.NO_POWER); return; }
            energy.extract(IGNITION_ENERGY, Action.EXECUTE, AutomationType.INTERNAL);
            ignitionTicks++; lastEnergy = -IGNITION_ENERGY; state(Status.IGNITING); markDirty(); return;
        }
        boolean boosted = catalystTicks > 0 || !outputTank.isEmpty();
        long generated = boosted ? FUSION_BOOST : FUSION_BASE;
        if (energy.getNeeded() < generated) { state(Status.OUTPUT_FULL); return; }
        if (boosted) {
            if (catalystTicks == 0) { outputTank.shrinkStack(1, Action.EXECUTE); catalystTicks = 200; }
            catalystTicks--;
        }
        inputTank.shrinkStack(50, Action.EXECUTE); secondaryTank.shrinkStack(50, Action.EXECUTE);
        energy.insert(generated, Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = generated; state(Status.RUNNING); markDirty();
    }

    public long focusCoilMask() { return focusCoils; }
    public int synthesisRate() {
        return focusCoils == SynthesisCoils.FULL ? SynthesisCoils.MAX_RATE
              : SynthesisCoils.BASE_RATE + Long.bitCount(focusCoils) * SynthesisCoils.PER_COIL;
    }

    private void synthesize() {
        if (outputTank.getNeeded() == 0) { state(Status.OUTPUT_FULL); return; }
        if (inputTank.getStored() < 100) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < SYNTHESIS_ENERGY) { state(Status.NO_POWER); return; }
        long count = Math.min(synthesisRate(), Math.min(outputTank.getNeeded(), Math.min(inputTank.getStored() / 100, energy.getEnergy() / SYNTHESIS_ENERGY)));
        inputTank.shrinkStack(100 * count, Action.EXECUTE);
        energy.extract(SYNTHESIS_ENERGY * count, Action.EXECUTE, AutomationType.INTERNAL);
        outputTank.insert(MekanismChemicals.ANTIMATTER.asStack(count), Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = -SYNTHESIS_ENERGY * count; lastProduced = count; state(Status.RUNNING); markDirty();
    }

    private void condense() {
        if (lunar && lunarParallel > 0) {
            runLunarBatch(lunarParallel);
            return;
        }
        // Paid ticks can exceed a batch after native cache merging. Redeem them exactly once before charging new work.
        if (progress >= UNITS_PER_MB && outputTank.getNeeded() > 0) {
            long completed = Math.min(progress / UNITS_PER_MB, outputTank.getNeeded());
            outputTank.insert(ArmoryChemicals.DARK_MATTER.asStack(completed), Action.EXECUTE, AutomationType.INTERNAL);
            progress -= completed * UNITS_PER_MB; lastProduced = completed; markDirty();
        }
        if (outputTank.getNeeded() == 0) { state(Status.OUTPUT_FULL); return; }
        if (lunar) {
            // Size the batch once. A trickle feed can still advance a single lane.
            long available = Math.min(energy.getEnergy() / CONDENSER_ENERGY,
                  Math.min(inputTank.getStored() / 5, secondaryTank.getStored() / 50));
            long lanes = Math.min(outputTank.getNeeded(), (available + progress) / UNITS_PER_MB);
            runLunarBatch(Math.clamp(lanes, 1, LUNAR_MAX_PARALLEL));
            return;
        }
        if (inputTank.getStored() < 5 || secondaryTank.getStored() < 50) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < CONDENSER_ENERGY) { state(Status.NO_POWER); return; }
        inputTank.shrinkStack(5, Action.EXECUTE); secondaryTank.shrinkStack(50, Action.EXECUTE);
        energy.extract(CONDENSER_ENERGY, Action.EXECUTE, AutomationType.INTERNAL);
        progress++; lastEnergy = -CONDENSER_ENERGY;
        if (progress >= UNITS_PER_MB) {
            outputTank.insert(ArmoryChemicals.DARK_MATTER.asStack(1), Action.EXECUTE, AutomationType.INTERNAL);
            progress -= UNITS_PER_MB; lastProduced++;
        }
        state(Status.RUNNING); markDirty();
    }

    private void runLunarBatch(int lanes) {
        if (outputTank.getNeeded() < lanes) { state(Status.OUTPUT_FULL); return; }
        int total = lanes * UNITS_PER_MB;
        // Charge the difference between cumulative quotas. No per-lane loops or rounding losses.
        long next = Math.ceilDiv((progress * LUNAR_TICKS / total + 1) * total, LUNAR_TICKS);
        long units = next - progress;
        long cost = units * CONDENSER_ENERGY;
        if (inputTank.getStored() < 5 * units || secondaryTank.getStored() < 50 * units) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < cost) { state(Status.NO_POWER); return; }
        inputTank.shrinkStack(5 * units, Action.EXECUTE);
        secondaryTank.shrinkStack(50 * units, Action.EXECUTE);
        energy.extract(cost, Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = -cost;
        paidFullBatch = lanes == LUNAR_MAX_PARALLEL;
        if (next == total) {
            outputTank.insert(ArmoryChemicals.DARK_MATTER.asStack(lanes), Action.EXECUTE, AutomationType.INTERNAL);
            lastProduced += lanes;
            progress = 0;
            lunarParallel = 0;
        } else {
            progress = next;
            lunarParallel = lanes;
        }
        state(Status.RUNNING);
        markDirty();
    }

    public boolean fullLoadPaid() { return paidFullBatch; }

    /** Sample existing containers and cached port modes only. Do not query neighboring capabilities. */
    public void writeDiagnostics(CompoundTag out) {
        var current = enabled ? Status.values()[status] : Status.DISABLED;
        boolean running = current == Status.RUNNING;
        long units = 1;
        if (lunar) {
            int lanes = Math.max(1, lunarParallel);
            long total = (long) lanes * UNITS_PER_MB;
            units = Math.max(1, Math.ceilDiv((progress * LUNAR_TICKS / total + 1) * total, LUNAR_TICKS) - progress);
            out.putInt("parallel", paidFullBatch ? LUNAR_MAX_PARALLEL : lunarParallel);
        }
        boolean power = switch (kind) {
            case CORONA -> ignitionTicks >= CORONA_IGNITION_TICKS || ignitionEnergy.getEnergy() >= CORONA_IGNITION_ENERGY;
            case FUSION -> ignitionTicks >= 200 || energy.getEnergy() >= IGNITION_ENERGY;
            case SYNTHESIS -> energy.getEnergy() >= SYNTHESIS_ENERGY;
            case CONDENSER -> energy.getEnergy() >= units * CONDENSER_ENERGY;
        };
        boolean fuel = switch (kind) {
            case CORONA -> generationRemaining > 0 || !inputTank.isEmpty();
            case FUSION -> inputTank.getStored() >= 50 && secondaryTank.getStored() >= 50;
            case SYNTHESIS -> inputTank.getStored() >= 100;
            case CONDENSER -> inputTank.getStored() >= units * 5 && secondaryTank.getStored() >= units * 50;
        };
        out.putBoolean("power", running || current == Status.IGNITING || power);
        out.putBoolean("fuel", running || fuel);
        out.putBoolean("enabled", enabled);
        out.putBoolean("running", running);
        out.putString("status", current.name().toLowerCase(java.util.Locale.ROOT));
        out.putBoolean("outputPort", hasOutputPort());
    }

    private boolean hasOutputPort() {
        for (var target : energyTargets) if (target.isActive().getAsBoolean()) return true;
        for (var target : chemicalTargets) if (target.isActive().getAsBoolean()) return true;
        return false;
    }

    public boolean horizonOpen() {
        return gate == null ? stableHorizon : gate.open();
    }

    public boolean isMaintenanceDeck(BlockPos floor) {
        return lunar && floor.getY() == getMinPos().getY() && locations.contains(floor);
    }

    public boolean operating() {
        return isFormed() && (status == Status.RUNNING.ordinal() || status == Status.IGNITING.ordinal());
    }

    private void state(Status value) { status = value.ordinal(); }
    public long processTicks() {
        if (kind == MegastructureKind.FUSION || kind == MegastructureKind.CORONA) return ignitionTicks;
        if (lunar) {
            int total = Math.max(1, lunarParallel) * UNITS_PER_MB;
            return progress % total * LUNAR_TICKS / total;
        }
        return progress % UNITS_PER_MB;
    }
    public double scaledProgress() {
        if (kind == MegastructureKind.SYNTHESIS) return Math.min(1D, (double) lastProduced / synthesisRate());
        return (double) processTicks() / (kind == MegastructureKind.CORONA ? CORONA_IGNITION_TICKS : lunar ? LUNAR_TICKS : UNITS_PER_MB);
    }
    public void setMuted(boolean value) {
        if (muted != value) {
            muted = value;
            controllerChanged = true;
            markDirty();
        }
    }

    public void setEnabled(boolean value) { if (enabled != value) { enabled = value; if (!value && gate != null) gate.close(); markDirty(); } }
    @Override public void remove(Level world, mekanism.common.lib.multiblock.Structure oldStructure) {
        // Native invalidation clears inventoryID before its end-of-tick cache flush. Preserve same-tick transfers and paid work first.
        if (!world.isClientSide && inventoryID != null) {
            dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures.family(kind).manager.handleDirtyMultiblock(this);
        }
        if (gate != null) gate.close();
        gate = null;
        stableHorizon = false;
        hazard = null;
        super.remove(world, oldStructure);
    }
    @Override protected void updateEjectors(Level world) {
        energyTargets.clear(); chemicalTargets.clear();
        for (var valve : valves) {
            ArmoryMultiblockTile port = WorldUtils.getTileEntity(ArmoryMultiblockTile.class, world, valve.location);
            if (port != null) port.addTargets(energyTargets, chemicalTargets, valve.side);
        }
    }
    @Override public void writeUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        super.writeUpdateTag(tag, provider); tag.putInt("armory_status", status); tag.putLong("armory_power", lastEnergy);
        tag.putBoolean("armory_muted", muted);
        if (lunar) tag.putBoolean("armory_horizon", stableHorizon);
        if (kind == MegastructureKind.SYNTHESIS) tag.putLong("armory_coils", focusCoils);
        tag.putBoolean("armory_rotated", rotated); tag.putInt("armory_ignition", ignitionTicks);
    }
    @Override public void readUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        super.readUpdateTag(tag, provider); status = tag.getInt("armory_status"); lastEnergy = tag.getLong("armory_power");
        lunar = kind == MegastructureKind.CONDENSER && getBounds() != null && getBounds().height() == LunarArray.HEIGHT;
        muted = tag.getBoolean("armory_muted");
        stableHorizon = lunar && tag.getBoolean("armory_horizon");
        if (kind == MegastructureKind.SYNTHESIS) focusCoils = tag.getLong("armory_coils") & SynthesisCoils.FULL;
        rotated = tag.getBoolean("armory_rotated"); ignitionTicks = tag.getInt("armory_ignition");
    }
}
