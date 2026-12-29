package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingController;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCache;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellRecipes.Plan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.config.MekanismConfig;
import mekanism.common.tile.TileEntityChemicalTank.GasMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

public final class Cell extends ProcessingController {
    // Native cache and NBT retain the largest legal inventory across disassembly and downsizing.
    public static final int MAX_TANK = tankCapacity(18);

    public static int tankCapacity(int length) {
        int size = Math.clamp(length, 5, 18);
        return 7 * 5 * size * MB_PER_BLOCK;
    }

    @Override public int tankCapacity() { return tankCapacity(length); }

    public static final int PER_ELECTRODE = 1_800;
    final int[] stored = new int[2];
    final ChemicalStack[] products = {ChemicalStack.EMPTY, ChemicalStack.EMPTY};
    final GasMode[] modes = {GasMode.IDLE, GasMode.IDLE};
    private final Map<BlockPos, CellPort> ports = new HashMap<>();
    private CellRecipes index;
    private RecipeManager manager;
    private List<Plan> choices = List.of();
    private @Nullable ResourceLocation selected;
    private @Nullable Plan plan;
    private @Nullable CellShape shape;
    private boolean dirty = true, replan = true;
    private int retry, syncDelay, selection = -1;
    boolean paused;
    FluidStack input = FluidStack.EMPTY;
    int amount, energy, rate, status;
    public int length, visual;
    public BlockPos origin = BlockPos.ZERO;
    public FluidStack visualInput = FluidStack.EMPTY;
    public ChemicalStack left = ChemicalStack.EMPTY, right = ChemicalStack.EMPTY;
    private Plan lastPlan;
    private BlockPos inlet;
    private long inletUntil;

    void filled(BlockPos port) {
        inlet = port;
        inletUntil = level.getGameTime() + 10;
    }

    // Encode a single recent inlet in local coordinates, even with many pipes feeding the array.
    private int inletBits() {
        if (shape == null || inlet == null || level.getGameTime() >= inletUntil) return 0;
        var facing = getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        var across = facing.getClockWise();
        int x = inlet.getX() - worldPosition.getX(), z = inlet.getZ() - worldPosition.getZ();
        int column = 3 + x * across.getStepX() + z * across.getStepZ();
        int row = -x * facing.getStepX() - z * facing.getStepZ();
        return Math.clamp(column, 1, 5) << 8 | Math.clamp(row, 1, length - 2) << 11;
    }

    public Cell(BlockPos pos, BlockState state) {
        super(Electrolysis.TILE.get(), pos, state, ArmorySounds.ELECTROLYSIS, ProcessingCache.Family.CELL);
    }

    int weight() { return shape == null ? 0 : shape.weight(); }
    int choiceCount() { return choices.size(); }
    int selectedIndex() { return selection; }
    ChemicalStack product(int i) { return stored[i] > 0 ? products[i] : plan == null ? ChemicalStack.EMPTY : plan.output(i); }

    private void refresh() {
        if (index == null || index.obsolete() || manager != level.getRecipeManager()) {
            manager = level.getRecipeManager();
            index = CellRecipes.get(manager);
            replan = true;
        }
        if (!replan) return;
        Plan previous = plan;
        choices = index.from(input);
        plan = selected == null && choices.size() == 1 ? choices.getFirst() : lookup(selected);
        // A reloaded recipe must never silently inherit permission to vent a different chemical.
        if (previous != null && plan != null) {
            for (int i = 0; i < 2; i++) {
                if (!ChemicalStack.isSameChemical(previous.output(i), plan.output(i))) modes[i] = GasMode.IDLE;
            }
        }
        selection = plan == null ? -1 : choices.indexOf(plan);
        replan = false;
    }

    private @Nullable Plan lookup(@Nullable ResourceLocation id) {
        if (id != null) for (Plan p : choices) if (p.id().equals(id)) return p;
        return null;
    }

    boolean accepts(FluidStack stack) {
        if (stack.isEmpty()) return false;
        refresh();
        if (FluidStack.isSameFluidSameComponents(input, stack)) return !choices.isEmpty();
        return amount == 0 && !index.from(stack).isEmpty();
    }

    void setInput(FluidStack stack) {
        if (!FluidStack.isSameFluidSameComponents(input, stack)) {
            if (!input.isEmpty()) modes[0] = modes[1] = GasMode.IDLE;
            input = stack.copyWithAmount(1);
            selected = null;
            replan = true;
            refresh();
        }
    }

    private boolean compatible(Plan p) {
        for (int i = 0; i < 2; i++) {
            if (stored[i] > 0 && !ChemicalStack.isSameChemical(products[i], p.output(i))) return false;
        }
        return true;
    }

    boolean select(ResourceLocation id) {
        if (!valid()) return false;
        refresh();
        Plan next = lookup(id);
        if (next == null || !compatible(next)) return false;
        if (plan != next) modes[0] = modes[1] = GasMode.IDLE;
        selected = id;
        plan = next;
        selection = choices.indexOf(plan);
        setChanged();
        return true;
    }

    private InteriorUpdates watch() { return ((InteriorUpdates.Access) level).armory$interiorUpdates(); }

    public void changed(BlockPos pos, BlockState before, BlockState after) {
        if (shape == null || !shape.contains(pos)) return;
        if (before.is(Electrolysis.PORT.get()) && after.is(Electrolysis.PORT.get())) ports.remove(pos);
        else dirty = true;
    }

    @Override public boolean covers(BlockPos pos) { return valid() && shape.contains(pos); }

    public boolean owns(BlockPos pos) { return shape != null && shape.ports().contains(pos); }
    boolean bound(BlockPos pos, CellPort port) { return ports.get(pos) == port && valid(); }
    boolean valid() { return !dirty && !isRemoved() && shape != null && level.hasChunksAt(shape.min(), shape.max()); }

    CellPort port(BlockPos pos, int mode) {
        CellPort endpoint = ports.get(pos);
        if (endpoint == null || endpoint.mode != mode) {
            endpoint = new CellPort(this, pos.immutable(), mode);
            ports.put(pos.immutable(), endpoint);
        }
        return endpoint;
    }

    private void detach() {
        if (shape == null) return;
        var old = shape;
        shape = null;
        length = 0;
        ports.clear();
        inlet = null;
        watch().watchCell(this, old.min(), old.max(), false);
        for (var pos : old.ports()) level.invalidateCapabilities(pos);
    }

    @Override public void setRemoved() { detach(); super.setRemoved(); }
    @Override public void onChunkUnloaded() { detach(); super.onChunkUnloaded(); }

    @Override public void writeDiagnostics(CompoundTag out) {
        writeDiagnostics(out, status, !paused, energy >= (plan == null ? 1 : plan.cost()),
              amount >= (plan == null ? 1 : plan.input()));
    }

    @Override protected boolean processingVisual() { return length > 0 && (visual & 128) != 0; }

    void tick() {
        if (dirty || (shape == null ? --retry <= 0 : !valid())) {
            detach();
            retry = 20;
            shape = CellShape.find(level, worldPosition, getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
            if (shape != null && !bindInventory(shape.min(), shape.max())) shape = null;
            dirty = false;
            if (shape != null) {
                origin = shape.min();
                length = shape.length();
                watch().watchCell(this, origin, shape.max(), true);
                for (var pos : shape.ports()) level.invalidateCapabilities(pos);
            }
            visual = -1;
        }
        rate = 0;
        if (shape != null) {
            refresh();
            status = process();
            if (rate > 0) pulseField();
        } else status = 0;
        if (visual == -1 || --syncDelay <= 0) {
            syncDelay = 5;
            int next = (amount == 0 ? 0 : fillPercent(amount)) | (rate > 0 ? 128 : 0) | inletBits();
            if (next != visual || lastPlan != plan || visualInput != input) {
                visual = next;
                visualInput = input;
                lastPlan = plan;
                left = plan == null ? ChemicalStack.EMPTY : plan.left();
                right = plan == null ? ChemicalStack.EMPTY : plan.right();
                var state = getBlockState();
                level.sendBlockUpdated(worldPosition, state, state, 2);
            }
        }
    }

    private int limit(int i) {
        return switch (modes[i]) {
            case DUMPING -> 0;
            case DUMPING_EXCESS -> (int) (tankCapacity() * MekanismConfig.general.dumpExcessKeepRatio.get());
            default -> tankCapacity();
        };
    }

    // Validate both products before charging. One calculation per side, independent of throughput.
    private int process() {
        for (int i = 0; i < 2; i++) {
            int keep = limit(i);
            if (modes[i] != GasMode.IDLE && stored[i] > keep) {
                stored[i] = keep;
                setChanged();
            }
        }
        if (paused) return 1;
        if (amount == 0) return 2;
        if (plan == null) return choices.isEmpty() ? 3 : 4;
        if (!compatible(plan)) return 5;
        int cost = plan.cost();
        if (amount < plan.input()) return 2;
        if (energy < cost) return 6;
        int count = Math.min(weight() * PER_ELECTRODE, Math.min(amount / plan.input(), energy / cost));
        for (int i = 0; i < 2; i++) {
            if (modes[i] == GasMode.IDLE) count = (int) Math.min(count, (tankCapacity() - stored[i]) / plan.output(i).getAmount());
        }
        if (count <= 0) return 7;
        rate = count;
        amount -= count * plan.input();
        energy -= count * cost;
        for (int i = 0; i < 2; i++) {
            products[i] = plan.output(i);
            long per = Math.min(tankCapacity(), products[i].getAmount());
            stored[i] = (int) Math.min(limit(i), stored[i] + per * count);
        }
        setChanged();
        return 8;
    }

    @Override protected void writeTanks(ProcessingCache target, CompoundTag settings) {
        target.getFluidTanks(null).getFirst().setStack(input.copyWithAmount(amount));
        settings.remove("Amount");
        for (int i = 0; i < 2; i++) {
            target.getChemicalTanks(null).get(i).setStack(products[i].copyWithAmount(stored[i]));
            settings.remove("Stock" + i);
        }
    }

    @Override protected void readTanks(ProcessingCache source, CompoundTag settings, HolderLookup.Provider lookup) {
        var feed = source.getFluidTanks(null).getFirst().getFluid();
        settings.putInt("Amount", feed.getAmount());
        if (!feed.isEmpty()) settings.put("Feed", feed.copyWithAmount(1).save(lookup));
        for (int i = 0; i < 2; i++) {
            var stack = source.getChemicalTanks(null).get(i).getStack();
            if (!stack.isEmpty()) settings.put("Stock" + i, stack.save(lookup));
        }
    }

    @Override protected void writeProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        tag.put("Feed", input.saveOptional(lookup));
        tag.putInt("Amount", amount);
        tag.putInt("Energy", energy);
        tag.putBoolean("Paused", paused);
        if (selected != null) tag.putString("Recipe", selected.toString());
        for (int i = 0; i < 2; i++) {
            tag.putInt("Mode" + i, modes[i].ordinal());
            if (stored[i] > 0) tag.put("Stock" + i, products[i].copyWithAmount(stored[i]).save(lookup));
        }
    }

    @Override protected void readProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        if (tag.contains("Visual")) {
            visual = tag.getInt("Visual");
            length = tag.getInt("Length");
            origin = BlockPos.of(tag.getLong("Origin"));
            visualInput = FluidStack.parseOptional(lookup, tag.getCompound("Feed"));
            left = ChemicalStack.parseOptional(lookup, tag.getCompound("Left"));
            right = ChemicalStack.parseOptional(lookup, tag.getCompound("Right"));
            return;
        }
        input = FluidStack.parseOptional(lookup, tag.getCompound("Feed"));
        amount = input.isEmpty() ? 0 : Math.clamp(tag.getInt("Amount"), 0, MAX_TANK);
        energy = Math.clamp(tag.getInt("Energy"), 0, POWER + MAX_TANK);
        paused = tag.getBoolean("Paused");
        selected = tag.contains("Recipe") ? ResourceLocation.tryParse(tag.getString("Recipe")) : null;
        for (int i = 0; i < 2; i++) {
            int mode = tag.getInt("Mode" + i);
            modes[i] = mode < 0 || mode >= GasMode.values().length ? GasMode.IDLE : GasMode.values()[mode];
            products[i] = ChemicalStack.parseOptional(lookup, tag.getCompound("Stock" + i));
            stored[i] = Math.clamp(products[i].getAmount(), 0, MAX_TANK);
        }
        dirty = replan = true;
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider lookup) {
        var tag = super.getUpdateTag(lookup);
        tag.putInt("Visual", visual);
        tag.putInt("Length", length);
        tag.putLong("Origin", origin.asLong());
        tag.put("Feed", visualInput.saveOptional(lookup));
        tag.put("Left", left.saveOptional(lookup));
        tag.put("Right", right.saveOptional(lookup));
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
