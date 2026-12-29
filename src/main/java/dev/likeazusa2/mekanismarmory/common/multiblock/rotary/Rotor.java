package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingController;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCache;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorRecipes.Plan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.fluids.FluidStack;
import mekanism.api.chemical.ChemicalStack;
import org.jetbrains.annotations.Nullable;

public final class Rotor extends ProcessingController {
    // Native cache and NBT retain the largest legal inventory across disassembly and downsizing.
    public static final int MAX_TANK = tankCapacity(8);

    public static int tankCapacity(int rings) {
        int size = Math.clamp(rings, 1, 8);
        return 7 * 8 * (2 * size + 1) * MB_PER_BLOCK;
    }

    @Override public int tankCapacity() { return tankCapacity(rings); }

    private final Map<BlockPos, RotorPort> ports = new HashMap<>();
    private RotorRecipes index;
    private RecipeManager manager;
    private List<Plan> choices = List.of();
    private final ResourceLocation[] selected = new ResourceLocation[2];
    private @Nullable Plan plan;
    private @Nullable RotorShape shape;
    private boolean dirty = true, replan = true;
    private int retry, work, samples, lastVisual = -1;
    private Product lastLiquid, lastGas;
    final Product[] contents = {Product.EMPTY, Product.EMPTY};
    final int[] stored = new int[2];
    boolean paused;
    int feed, energy, rate, status, selection = -1;
    public int rings, visual;
    // Quantized tank snapshots for the block renderer. Processing and the menu use exact amounts.
    public int liquidLevel, gasLevel;
    public FluidStack liquid = FluidStack.EMPTY;
    public ChemicalStack gas = ChemicalStack.EMPTY;

    public Rotor(BlockPos pos, BlockState state) { super(PhaseRotary.TILE.get(), pos, state, ArmorySounds.ROTARY, ProcessingCache.Family.ROTOR); }

    int strong() { return shape == null ? 0 : shape.resonant(); }
    int capacity() { return rings * 16_000 + strong() * 16_000 / 24; }
    int choiceCount() { return choices.size(); }

    private void refresh() {
        if (index == null || index.obsolete() || manager != level.getRecipeManager()) {
            manager = level.getRecipeManager();
            index = RotorRecipes.get(manager);
            replan = true;
        }
        if (!replan) return;
        choices = index.from(contents[feed]);
        selection = selected[feed] == null && choices.size() == 1 ? 0 : -1;
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).id().equals(selected[feed])) { selection = i; break; }
        }
        plan = selection < 0 ? null : choices.get(selection);
        replan = false;
    }

    boolean accepts(Product source) {
        if (source.empty() || source.gas() != (feed == 1)) return false;
        refresh();
        if (contents[feed].equals(source)) return !choices.isEmpty();
        return stored[feed] == 0 && !index.from(source).isEmpty();
    }

    void insert(Product source, int amount) {
        if (!contents[feed].equals(source)) {
            contents[feed] = source;
            selected[feed] = null;
            replan = true;
            refresh();
        }
        stored[feed] += amount;
        setChanged();
    }

    private boolean fits(Plan p) {
        return stored[1-feed] == 0 || contents[1-feed].equals(p.result());
    }

    boolean select(ResourceLocation id) {
        if (!valid()) return false;
        refresh();
        for (int i = 0; i < choices.size(); i++) {
            var next = choices.get(i);
            if (!next.id().equals(id) || !fits(next)) continue;
            selected[feed] = id;
            plan = next;
            selection = i;
            setChanged();
            return true;
        }
        return false;
    }

    void control(int button) {
        if (button == 0) {
            feed = 1 - feed;
            replan = true;
            refresh();
        } else paused = !paused;
        if (shape != null) for (var pos : shape.ports()) level.invalidateCapabilities(pos);
        rate = 0;
        work = samples = 0;
        lastVisual = -1;
        setChanged();
    }

    private InteriorUpdates watch() { return ((InteriorUpdates.Access) level).armory$interiorUpdates(); }

    public void changed(BlockPos pos, BlockState before, BlockState after) {
        if (shape == null || !shape.contains(pos)) return;
        if (before.is(PhaseRotary.PORT.get()) && after.is(PhaseRotary.PORT.get())) ports.remove(pos);
        else dirty = true;
    }

    @Override public boolean covers(BlockPos pos) { return valid() && shape.contains(pos); }

    public boolean owns(BlockPos pos) { return shape != null && shape.ports().contains(pos); }
    boolean bound(BlockPos pos, RotorPort port) { return ports.get(pos) == port && valid(); }
    boolean valid() { return !dirty && !isRemoved() && shape != null && level.hasChunksAt(shape.min(), shape.max()); }

    RotorPort port(BlockPos pos, int mode) {
        RotorPort endpoint = ports.get(pos);
        if (endpoint == null || endpoint.mode != mode) {
            endpoint = new RotorPort(this, pos.immutable(), mode);
            ports.put(pos.immutable(), endpoint);
        }
        return endpoint;
    }

    private void detach() {
        if (shape == null) return;
        var old = shape;
        shape = null;
        rings = 0;
        ports.clear();
        watch().watchRotor(this, old.min(), old.max(), false);
        for (var pos : old.ports()) level.invalidateCapabilities(pos);
    }

    @Override public void setRemoved() { detach(); super.setRemoved(); }
    @Override public void onChunkUnloaded() { detach(); super.onChunkUnloaded(); }

    @Override public void writeDiagnostics(CompoundTag out) {
        out.putBoolean("rotary", true);
        writeDiagnostics(out, status, !paused, energy >= RotorRecipes.cost(),
              stored[feed] >= (plan == null ? 1 : plan.input()));
    }

    @Override protected boolean processingVisual() { return rings > 0 && visual != 0; }

    void tick() {
        if (dirty || (shape == null ? --retry <= 0 : !valid())) {
            detach();
            retry = 20;
            shape = RotorShape.find(level, worldPosition, getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
            if (shape != null && !bindInventory(shape.min(), shape.max().below(7))) shape = null;
            dirty = false;
            if (shape != null) {
                rings = shape.rings();
                watch().watchRotor(this, shape.min(), shape.max(), true);
                for (var pos : shape.ports()) level.invalidateCapabilities(pos);
            }
            work = samples = 0;
            lastVisual = -1;
        }
        rate = 0;
        if (shape != null) {
            refresh();
            status = process();
            if (rate > 0) pulseField();
        } else status = 0;
        // Average short input pulses over the sync window so intermittent pipes stay visible.
        work += rate;
        if (++samples >= 5 || lastVisual < 0) {
            int next = work == 0 ? 0 : (Math.ceilDiv(work * 16, samples * capacity()) | feed << 5);
            work = samples = 0;
            syncVisual(next);
        }
    }

    private void syncVisual(int next) {
        int fluidFill = rings == 0 ? 0 : fillPercent(stored[0]);
        int gasFill = rings == 0 ? 0 : fillPercent(stored[1]);
        // The beam still needs both tints when the last batch emptied one side.
        Product fluidType = next != 0 || fluidFill > 0 ? contents[0] : Product.EMPTY;
        Product gasType = next != 0 || gasFill > 0 ? contents[1] : Product.EMPTY;
        if (next == lastVisual && liquidLevel == fluidFill && gasLevel == gasFill
              && lastLiquid == fluidType && lastGas == gasType) return;
        visual = lastVisual = next;
        liquidLevel = fluidFill;
        gasLevel = gasFill;
        lastLiquid = fluidType;
        lastGas = gasType;
        liquid = fluidType.fluid();
        gas = gasType.chemical();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
    }

    private int process() {
        if (paused) return 1;
        if (stored[feed] == 0) return 2;
        if (plan == null) return choices.isEmpty() ? 3 : 4;
        if (!fits(plan)) return 5;
        if (stored[feed] < plan.input()) return 2;
        long cost = RotorRecipes.cost();
        if (energy < cost) return 6;
        int out = 1 - feed;
        int count = Math.min(capacity(), Math.min((int)(energy / cost), Math.min(stored[feed] / plan.input(),
              (tankCapacity() - stored[out]) / plan.output())));
        if (count <= 0) return 7;
        rate = count;
        stored[feed] -= count * plan.input();
        energy -= (int)(count * cost);
        if (!contents[out].equals(plan.result())) {
            contents[out] = plan.result();
            selected[out] = null;
        }
        stored[out] += count * plan.output();
        setChanged();
        return 8;
    }

    @Override protected void writeTanks(ProcessingCache target, CompoundTag settings) {
        target.getFluidTanks(null).getFirst().setStack(contents[0].fluid().copyWithAmount(stored[0]));
        target.getChemicalTanks(null).getFirst().setStack(contents[1].chemical().copyWithAmount(stored[1]));
        settings.remove("Amount0");
        settings.remove("Amount1");
    }

    @Override protected void readTanks(ProcessingCache source, CompoundTag settings, HolderLookup.Provider lookup) {
        var fluid = source.getFluidTanks(null).getFirst().getFluid();
        var gas = source.getChemicalTanks(null).getFirst().getStack();
        settings.putInt("Amount0", fluid.getAmount());
        settings.putInt("Amount1", Math.toIntExact(gas.getAmount()));
        if (!fluid.isEmpty()) settings.put("Fluid", fluid.save(lookup));
        if (!gas.isEmpty()) settings.put("Gas", gas.save(lookup));
    }

    @Override protected void writeProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        tag.put("Fluid", contents[0].fluid().saveOptional(lookup));
        tag.put("Gas", contents[1].chemical().saveOptional(lookup));
        tag.putInt("Energy", energy);
        tag.putBoolean("Condensing", feed == 1);
        tag.putBoolean("Paused", paused);
        for (int i = 0; i < 2; i++) {
            tag.putInt("Amount" + i, stored[i]);
            if (selected[i] != null) tag.putString("Recipe" + i, selected[i].toString());
        }
    }

    @Override protected void readProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        if (tag.contains("Visual")) {
            visual = tag.getInt("Visual");
            rings = tag.getInt("Rings");
            liquidLevel = Math.clamp(tag.getByte("LiquidLevel"), 0, 100);
            gasLevel = Math.clamp(tag.getByte("GasLevel"), 0, 100);
            liquid = FluidStack.parseOptional(lookup, tag.getCompound("Fluid"));
            gas = ChemicalStack.parseOptional(lookup, tag.getCompound("Gas"));
            return;
        }
        contents[0] = Product.of(FluidStack.parseOptional(lookup, tag.getCompound("Fluid")));
        contents[1] = Product.of(ChemicalStack.parseOptional(lookup, tag.getCompound("Gas")));
        energy = Math.clamp(tag.getInt("Energy"), 0, POWER + MAX_TANK);
        feed = tag.getBoolean("Condensing") ? 1 : 0;
        paused = tag.getBoolean("Paused");
        for (int i = 0; i < 2; i++) {
            stored[i] = contents[i].empty() ? 0 : Math.clamp(tag.getInt("Amount" + i), 0, MAX_TANK);
            selected[i] = tag.contains("Recipe" + i) ? ResourceLocation.tryParse(tag.getString("Recipe" + i)) : null;
        }
        dirty = replan = true;
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider lookup) {
        var tag = super.getUpdateTag(lookup);
        tag.putInt("Visual", visual);
        tag.putInt("Rings", rings);
        tag.putByte("LiquidLevel", (byte) liquidLevel);
        tag.putByte("GasLevel", (byte) gasLevel);
        if (!liquid.isEmpty()) tag.put("Fluid", liquid.saveOptional(lookup));
        if (!gas.isEmpty()) tag.put("Gas", gas.saveOptional(lookup));
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
