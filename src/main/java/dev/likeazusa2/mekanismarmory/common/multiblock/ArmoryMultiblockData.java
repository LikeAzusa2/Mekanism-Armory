package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.recipe.PlantRecipe;
import dev.likeazusa2.mekanismarmory.common.recipe.StationRecipes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.chemical.attribute.ChemicalAttributeValidator;
import mekanism.common.capabilities.chemical.VariableCapacityChemicalTank;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.capabilities.energy.VariableCapacityEnergyContainer;
import mekanism.common.inventory.container.sync.dynamic.ContainerSync;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.util.CableUtils;
import mekanism.common.util.ChemicalUtil;
import mekanism.common.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;

public final class ArmoryMultiblockData extends MultiblockData {
    public static final long FUSION_BASE = 250_000_000L, FUSION_BOOST = 1_000_000_000L;
    public static final long SYNTHESIS_ENERGY = 40_000_000L, CONDENSER_ENERGY = 50_000_000L, IGNITION_ENERGY = 10_000_000L;
    public static final int LUNAR_TICKS = 60, LUNAR_MAX_PARALLEL = 100;
    public static final int CORONA_IGNITION_TICKS = 100;
    public static final long CORONA_IGNITION_ENERGY = 100_000_000L;
    public static final long CORONA_RATE = 200_000_000_000L, CORONA_YIELD = 6 * CORONA_RATE;
    // Old caches lack a recipe snapshot. Their paid units are legacy condenser ticks.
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

    private final ArmoryMultiblockTile owner;
    private StationRecipes catalog;
    private RecipeManager manager;
    private StationRecipes.Routes routes;
    // Lock a partially paid batch to its original terms across reloads and tank draining.
    private PlantRecipe paidRecipe;
    CompoundTag paidTerms;
    Map<CompoundTag, Long> deferred = Map.of();

    private void resumeDeferred(PlantRecipe recipe) {
        if (paidTerms != null || inputTank.isEmpty()) return;
        var key = routes.terms(recipe);
        var units = deferred.get(key);
        if (units == null) return;
        var remaining = new HashMap<>(deferred);
        remaining.remove(key);
        deferred = Map.copyOf(remaining);
        if (kind == MegastructureKind.FUSION) catalystTicks = Math.addExact(catalystTicks, units);
        else progress = Math.addExact(progress, units);
        markDirty();
    }

    void restoreTerms(CompoundTag terms) {
        paidTerms = terms;
        paidRecipe = null;
        catalog = null;
    }

    private StationRecipes.Routes routes() {
        Level level = owner.getLevel();
        if (level == null) return null;
        if (catalog == null || catalog.obsolete() || manager != level.getRecipeManager()) {
            manager = level.getRecipeManager();
            catalog = StationRecipes.get(manager);
            routes = catalog.routes(kind);
            paidRecipe = paidTerms == null ? null : routes.resume(paidTerms);
        }
        return routes;
    }

    private boolean accepts(ChemicalStack stack, int port) {
        var index = routes();
        if (index == null || paidTerms != null && paidRecipe == null) return false;
        if (port == 0) {
            var candidate = index.find(stack.getChemical());
            return candidate != null && (paidTerms == null || candidate == paidRecipe) && compatible(candidate);
        }
        var selected = paidRecipe != null ? paidRecipe : inputTank == null || inputTank.isEmpty() ? null : index.find(inputTank.getTypeHolder().value());
        return index.accepts(stack.getChemical(), port, selected);
    }

    public PlantRecipe recipe() {
        var index = routes();
        if (index == null) return null;
        if (paidTerms != null) return paidRecipe;
        return inputTank.isEmpty() ? index.first() : index.find(inputTank.getTypeHolder().value());
    }

    private boolean compatible(PlantRecipe r) {
        if (!inputTank.isEmpty() && !inputTank.isTypeEqual(r.primary().holder())) return false;
        if (r.inputs().size() > 1 && !secondaryTank.isEmpty() && !secondaryTank.isTypeEqual(r.secondary().holder())) return false;
        return r.output().isEmpty() || outputTank.isEmpty() || outputTank.isTypeEqual(r.product().holder());
    }

    public int lunarTicks() {
        var r = recipe();
        return r == null ? LUNAR_TICKS : r.lunarTicks();
    }

    public long coronaRate() {
        var r = recipe();
        return r == null ? CORONA_RATE : r.energyPerTick();
    }

    private long tankCapacity() {
        return (lunar ? LUNAR_VOLUME : kind.sizeX * kind.sizeY * kind.sizeZ) * 1_000_000L;
    }

    public ArmoryMultiblockData(ArmoryMultiblockTile tile, MegastructureKind kind) {
        super(tile); this.kind = kind; this.owner = tile;
        boolean corona = kind == MegastructureKind.CORONA;
        inputTank = VariableCapacityChemicalTank.input(this, this::tankCapacity,
              stack -> accepts(stack, 0), ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        secondaryTank = VariableCapacityChemicalTank.input(this, () -> corona || kind == MegastructureKind.SYNTHESIS ? 0 : tankCapacity(),
              stack -> accepts(stack, 1), ChemicalAttributeValidator.ALWAYS_ALLOW, this);
        outputTank = kind == MegastructureKind.FUSION
              ? VariableCapacityChemicalTank.input(this, this::tankCapacity, stack -> accepts(stack, 2), this)
              : VariableCapacityChemicalTank.output(this, () -> corona ? 0 : tankCapacity(), stack -> accepts(stack, 2), this);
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
        PlantRecipe r = recipe();
        if (!enabled) state(Status.DISABLED);
        else if (r == null || !compatible(r)) state(Status.NO_FUEL);
        else {
            if (!deferred.isEmpty()) resumeDeferred(r);
            switch (kind) {
                case FUSION -> fusion(r);
                case SYNTHESIS -> synthesize(r);
                case CONDENSER -> condense(r);
                case CORONA -> generateCorona(r);
            }
            if (progress > 0 || catalystTicks > 0 || generationRemaining > 0) {
                if (paidRecipe == null) {
                    paidRecipe = r;
                    paidTerms = routes.terms(r);
                }
            } else {
                paidRecipe = null;
                paidTerms = null;
            }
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
            CableUtils.emit(getActiveOutputs(energyTargets), energy, r == null ? FUSION_BOOST : r.catalyst().isPresent()
                  ? Math.max(r.energyPerTick(), r.catalyst().get().energyPerTick()) : r.energyPerTick());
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

    private void generateCorona(PlantRecipe r) {
        if (generationRemaining == 0 && inputTank.getStored() < r.primary().amount()) { state(Status.NO_FUEL); return; }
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
        // Convert exactly one fuel charge to a paid balance, even if the load accepts a single joule.
        if (generationRemaining == 0) {
            inputTank.shrinkStack(r.primary().amount(), Action.EXECUTE);
            generationRemaining = r.energy();
        }
        long offered = Math.min(generationRemaining, r.energyPerTick());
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

    private void fusion(PlantRecipe r) {
        if (inputTank.getStored() < r.primary().amount() || secondaryTank.getStored() < r.secondary().amount()) { state(Status.NO_FUEL); return; }
        if (ignitionTicks < 200) {
            if (energy.getEnergy() < IGNITION_ENERGY) { state(Status.NO_POWER); return; }
            energy.extract(IGNITION_ENERGY, Action.EXECUTE, AutomationType.INTERNAL);
            ignitionTicks++; lastEnergy = -IGNITION_ENERGY; state(Status.IGNITING); markDirty(); return;
        }
        var boost = r.catalyst().orElse(null);
        boolean boosted = boost != null && (catalystTicks > 0 || outputTank.isTypeEqual(boost.input().holder())
              && outputTank.getStored() >= boost.input().amount());
        long generated = boosted ? boost.energyPerTick() : r.energyPerTick();
        if (energy.getNeeded() < generated) { state(Status.OUTPUT_FULL); return; }
        if (boosted) {
            if (catalystTicks == 0) {
                outputTank.shrinkStack(boost.input().amount(), Action.EXECUTE);
                catalystTicks = boost.ticks();
            }
            catalystTicks--;
        }
        inputTank.shrinkStack(r.primary().amount(), Action.EXECUTE);
        secondaryTank.shrinkStack(r.secondary().amount(), Action.EXECUTE);
        energy.insert(generated, Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = generated; state(Status.RUNNING); markDirty();
    }

    public long focusCoilMask() { return focusCoils; }
    public int synthesisRate() {
        return focusCoils == SynthesisCoils.FULL ? SynthesisCoils.MAX_RATE
              : SynthesisCoils.BASE_RATE + Long.bitCount(focusCoils) * SynthesisCoils.PER_COIL;
    }

    private void synthesize(PlantRecipe r) {
        long cost = r.energyPerTick(), amount = r.primary().amount(), output = r.product().amount();
        if (outputTank.getNeeded() < output) { state(Status.OUTPUT_FULL); return; }
        if (inputTank.getStored() < amount) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < cost) { state(Status.NO_POWER); return; }
        long count = Math.min(synthesisRate(), Math.min(outputTank.getNeeded() / output,
              Math.min(inputTank.getStored() / amount, energy.getEnergy() / cost)));
        inputTank.shrinkStack(amount * count, Action.EXECUTE);
        energy.extract(cost * count, Action.EXECUTE, AutomationType.INTERNAL);
        outputTank.insert(r.product().stack(count), Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = -cost * count;
        lastProduced = output * count;
        state(Status.RUNNING);
        markDirty();
    }

    private void condense(PlantRecipe r) {
        long capacity = outputTank.getNeeded() / r.product().amount();
        // Merged or rebuilt frames may already have completely paid batches.
        if (lunarParallel == 0 && progress >= r.ticks() && capacity > 0) {
            long completed = Math.min(progress / r.ticks(), capacity);
            outputTank.insert(r.product().stack(completed), Action.EXECUTE, AutomationType.INTERNAL);
            progress -= completed * r.ticks();
            capacity -= completed;
            lastProduced = completed * r.product().amount();
            markDirty();
        }
        if (capacity == 0) { state(Status.OUTPUT_FULL); return; }
        long first = r.primary().amount() / r.ticks(), second = r.secondary().amount() / r.ticks();
        int lanes = 1;
        if (lunar) {
            if (lunarParallel != 0) lanes = lunarParallel;
            else {
                long available = Math.min(energy.getEnergy() / r.energyPerTick(),
                      Math.min(inputTank.getStored() / first, secondaryTank.getStored() / second));
                lanes = Math.clamp(Math.min(capacity, (available + progress) / r.ticks()), 1, LUNAR_MAX_PARALLEL);
            }
        }
        if (capacity < lanes) { state(Status.OUTPUT_FULL); return; }
        long total = (long) lanes * r.ticks();
        // Difference between cumulative quotas, with no per-lane loop or rounding loss.
        long next = lunar ? Math.ceilDiv((progress * r.lunarTicks() / total + 1) * total, r.lunarTicks()) : progress + 1;
        long units = next - progress, cost = units * r.energyPerTick();
        if (inputTank.getStored() < first * units || secondaryTank.getStored() < second * units) { state(Status.NO_FUEL); return; }
        if (energy.getEnergy() < cost) { state(Status.NO_POWER); return; }
        inputTank.shrinkStack(first * units, Action.EXECUTE);
        secondaryTank.shrinkStack(second * units, Action.EXECUTE);
        energy.extract(cost, Action.EXECUTE, AutomationType.INTERNAL);
        lastEnergy = -cost;
        paidFullBatch = lunar && lanes == LUNAR_MAX_PARALLEL;
        if (next == total) {
            outputTank.insert(r.product().stack(lanes), Action.EXECUTE, AutomationType.INTERNAL);
            lastProduced += lanes * r.product().amount();
            progress = 0;
            lunarParallel = 0;
        } else {
            progress = next;
            if (lunar) lunarParallel = lanes;
        }
        state(Status.RUNNING);
        markDirty();
    }

    public boolean fullLoadPaid() { return paidFullBatch; }

    /** Sample existing containers and cached port modes only. Do not query neighboring capabilities. */
    public void writeDiagnostics(CompoundTag out) {
        var current = enabled ? Status.values()[status] : Status.DISABLED;
        boolean running = current == Status.RUNNING;
        PlantRecipe r = recipe();
        long units = 1;
        if (lunar && r != null) {
            long total = (long) Math.max(1, lunarParallel) * r.ticks();
            units = Math.max(1, Math.ceilDiv((progress * r.lunarTicks() / total + 1) * total, r.lunarTicks()) - progress);
        }
        if (lunar) out.putInt("parallel", paidFullBatch ? LUNAR_MAX_PARALLEL : lunarParallel);
        boolean power = r != null && switch (kind) {
            case CORONA -> ignitionTicks >= CORONA_IGNITION_TICKS || ignitionEnergy.getEnergy() >= CORONA_IGNITION_ENERGY;
            case FUSION -> ignitionTicks >= 200 || energy.getEnergy() >= IGNITION_ENERGY;
            case SYNTHESIS, CONDENSER -> energy.getEnergy() >= units * r.energyPerTick();
        };
        boolean fuel = r != null && compatible(r) && switch (kind) {
            case CORONA -> generationRemaining > 0 || inputTank.getStored() >= r.primary().amount();
            case FUSION -> inputTank.getStored() >= r.primary().amount() && secondaryTank.getStored() >= r.secondary().amount();
            case SYNTHESIS -> inputTank.getStored() >= r.primary().amount();
            case CONDENSER -> inputTank.getStored() >= units * (r.primary().amount() / r.ticks())
                  && secondaryTank.getStored() >= units * (r.secondary().amount() / r.ticks());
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
        var r = recipe();
        if (r == null) return 0;
        if (lunar) {
            int total = Math.max(1, lunarParallel) * r.ticks();
            return progress % total * r.lunarTicks() / total;
        }
        return progress % r.ticks();
    }
    public double scaledProgress() {
        var r = recipe();
        if (r == null) return 0;
        if (kind == MegastructureKind.SYNTHESIS) return Math.min(1D, (double) lastProduced / (synthesisRate() * r.product().amount()));
        return (double) processTicks() / (kind == MegastructureKind.CORONA ? CORONA_IGNITION_TICKS
              : kind == MegastructureKind.FUSION ? 200 : lunar ? r.lunarTicks() : r.ticks());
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
