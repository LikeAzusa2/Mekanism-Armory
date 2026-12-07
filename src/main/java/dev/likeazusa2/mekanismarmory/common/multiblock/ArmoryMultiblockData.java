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
import mekanism.common.inventory.container.sync.dynamic.ContainerSync;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.util.CableUtils;
import mekanism.common.util.ChemicalUtil;
import mekanism.common.util.WorldUtils;
import mekanism.generators.common.registries.GeneratorsChemicals;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;

public final class ArmoryMultiblockData extends MultiblockData {
    public static final long FUSION_BASE = 250_000_000L, FUSION_BOOST = 1_000_000_000L;
    public static final long SYNTHESIS_ENERGY = 40_000_000L, CONDENSER_ENERGY = 50_000_000L, IGNITION_ENERGY = 10_000_000L;
    public final MegastructureKind kind;
    @ContainerSync public IChemicalTank inputTank;
    @ContainerSync public IChemicalTank secondaryTank;
    @ContainerSync public IChemicalTank outputTank;
    @ContainerSync public BasicEnergyContainer energy;
    @ContainerSync public long progress, catalystTicks, lastEnergy, lastProduced;
    @ContainerSync public int ignitionTicks, status;
    @ContainerSync public boolean enabled = true;
    public boolean rotated;
    private final List<EnergyOutputTarget> energyTargets = new ArrayList<>();
    private final List<CapabilityOutputTarget<IChemicalHandler>> chemicalTargets = new ArrayList<>();

    public enum Status { IDLE, RUNNING, IGNITING, NO_FUEL, NO_POWER, OUTPUT_FULL, DISABLED }

    public ArmoryMultiblockData(ArmoryMultiblockTile tile, MegastructureKind kind) {
        super(tile); this.kind = kind;
        inputTank = VariableCapacityChemicalTank.input(this, () -> kind == MegastructureKind.CONDENSER ? 64_000 : 1_000_000,
              stack -> kind == MegastructureKind.FUSION ? stack.is(GeneratorsChemicals.DEUTERIUM)
                    : kind == MegastructureKind.SYNTHESIS ? stack.is(MekanismChemicals.HYDROGEN) : stack.is(MekanismChemicals.ANTIMATTER),
              ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        secondaryTank = VariableCapacityChemicalTank.input(this, () -> kind == MegastructureKind.SYNTHESIS ? 0 : 1_000_000,
              stack -> kind == MegastructureKind.FUSION ? stack.is(GeneratorsChemicals.TRITIUM)
                    : kind == MegastructureKind.CONDENSER && stack.is(MekanismChemicals.LITHIUM), ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        outputTank = kind == MegastructureKind.FUSION
              ? VariableCapacityChemicalTank.input(this, () -> 64_000, stack -> stack.is(MekanismChemicals.ANTIMATTER), this)
              : VariableCapacityChemicalTank.output(this, () -> kind == MegastructureKind.CONDENSER ? 1_000 : 64_000,
                    stack -> kind == MegastructureKind.CONDENSER ? stack.is(ArmoryChemicals.DARK_MATTER) : stack.is(MekanismChemicals.ANTIMATTER), this);
        chemicalTanks.add(inputTank); chemicalTanks.add(secondaryTank); chemicalTanks.add(outputTank);
        energy = BasicEnergyContainer.create(kind.energyCapacity, type -> isFormed(), type -> isFormed(), this);
        energyContainers.add(energy);
    }

    @Override public boolean tick(Level world) {
        boolean packet = super.tick(world);
        if (world.isClientSide || !isFormed()) return packet;
        int oldStatus = status; long oldEnergy = lastEnergy, oldProduced = lastProduced;
        lastEnergy = 0; lastProduced = 0;
        if (!enabled) state(Status.DISABLED);
        else switch (kind) {
            case FUSION -> fusion();
            case SYNTHESIS -> synthesize();
            case CONDENSER -> condense();
        }
        if (kind == MegastructureKind.FUSION && ignitionTicks == 200) {
            CableUtils.emit(getActiveOutputs(energyTargets), energy, FUSION_BOOST);
        } else if (kind != MegastructureKind.FUSION && !outputTank.isEmpty()) {
            ChemicalUtil.emit(getActiveOutputs(chemicalTargets), outputTank);
        }
        return packet || oldStatus != status || oldEnergy != lastEnergy || oldProduced != lastProduced
              || (lastEnergy != 0 && world.getGameTime() % 5 == 0);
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

    private void synthesize() {
        if (outputTank.getNeeded() == 0) { state(Status.OUTPUT_FULL); return; }
        if (inputTank.getStored() < 100) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < SYNTHESIS_ENERGY) { state(Status.NO_POWER); return; }
        long count = Math.min(10, Math.min(outputTank.getNeeded(), Math.min(inputTank.getStored() / 100, energy.getEnergy() / SYNTHESIS_ENERGY)));
        inputTank.shrinkStack(100 * count, Action.EXECUTE);
        energy.extract(SYNTHESIS_ENERGY * count, Action.EXECUTE, AutomationType.INTERNAL);
        outputTank.insert(MekanismChemicals.ANTIMATTER.asStack(count), Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = -SYNTHESIS_ENERGY * count; lastProduced = count; state(Status.RUNNING); markDirty();
    }

    private void condense() {
        // Paid ticks can exceed a batch after native cache merging. Redeem them exactly once before charging new work.
        if (progress >= 200 && outputTank.getNeeded() > 0) {
            long completed = Math.min(progress / 200, outputTank.getNeeded());
            outputTank.insert(ArmoryChemicals.DARK_MATTER.asStack(completed), Action.EXECUTE, AutomationType.INTERNAL);
            progress -= completed * 200; lastProduced = completed; markDirty();
        }
        if (outputTank.getNeeded() == 0) { state(Status.OUTPUT_FULL); return; }
        if (inputTank.getStored() < 5 || secondaryTank.getStored() < 50) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < CONDENSER_ENERGY) { state(Status.NO_POWER); return; }
        inputTank.shrinkStack(5, Action.EXECUTE); secondaryTank.shrinkStack(50, Action.EXECUTE);
        energy.extract(CONDENSER_ENERGY, Action.EXECUTE, AutomationType.INTERNAL);
        progress++; lastEnergy = -CONDENSER_ENERGY;
        if (progress >= 200) {
            outputTank.insert(ArmoryChemicals.DARK_MATTER.asStack(1), Action.EXECUTE, AutomationType.INTERNAL);
            progress -= 200; lastProduced++;
        }
        state(Status.RUNNING); markDirty();
    }

    private void state(Status value) { status = value.ordinal(); }
    public double scaledProgress() { return kind == MegastructureKind.FUSION ? ignitionTicks / 200D : progress % 200 / 200D; }
    public void setEnabled(boolean value) { if (enabled != value) { enabled = value; markDirty(); } }
    @Override public void remove(Level world, mekanism.common.lib.multiblock.Structure oldStructure) {
        // Native invalidation clears inventoryID before its end-of-tick cache flush. Preserve same-tick transfers and paid work first.
        if (!world.isClientSide && inventoryID != null) {
            dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures.family(kind).manager.handleDirtyMultiblock(this);
        }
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
        tag.putBoolean("armory_rotated", rotated); tag.putInt("armory_ignition", ignitionTicks);
    }
    @Override public void readUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        super.readUpdateTag(tag, provider); status = tag.getInt("armory_status"); lastEnergy = tag.getLong("armory_power");
        rotated = tag.getBoolean("armory_rotated"); ignitionTicks = tag.getInt("armory_ignition");
    }
}
