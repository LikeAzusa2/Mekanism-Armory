package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingController;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCache;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Route;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.registries.MekanismFluids;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

public final class Tower extends ProcessingController {
    // Native cache and NBT retain the largest legal inventory across disassembly and downsizing.
    public static final int MAX_TANK = tankCapacity(10);

    public static int tankCapacity(int layers) {
        int size = Math.clamp(layers, 1, 10);
        return 7 * 7 * (size + 3) * MB_PER_BLOCK;
    }

    @Override public int tankCapacity() { return tankCapacity(layers); }

    public static final int JOULES = 100;
    // 240 resonant trays × 2 × 450 work / 12 steps per mB of gaseous lithium.
    private static final int WORK_PER_TRAY = 450;
    public static final int SLOTS = 9;
    final int[] stored = new int[SLOTS];
    final Product[] products = new Product[SLOTS];
    final Route[] plans = new Route[SLOTS];
    private final int[] progress = new int[SLOTS];
    private DistillationRoutes index;
    private net.minecraft.world.item.crafting.RecipeManager recipeManager;
    private List<Route> candidates = List.of();
    private boolean replan = true;
    FluidStack input = fluid(0, 1);
    private final Map<BlockPos, TowerPort> ports = new HashMap<>();
    private @Nullable TowerShape shape;
    private boolean dirty = true;
    private int cursor, retry, syncDelay, lastVisual = -1;
    int enabled = 1, active, energy, amount;
    // Compact client snapshot. No per-tray packets or transfer events.
    public BlockPos origin = BlockPos.ZERO;
    public int layers, visual;
    public FluidStack visualInput = FluidStack.EMPTY, condensate = FluidStack.EMPTY;
    public FluidStack lower = FluidStack.EMPTY, upper = FluidStack.EMPTY;

    public Tower(BlockPos pos, BlockState state) {
        super(Distillation.TILE.get(), pos, state, ArmorySounds.DISTILLATION, ProcessingCache.Family.TOWER);
        defaults();
    }

    private void defaults() {
        Arrays.fill(products, Product.EMPTY);
        products[0] = Product.of(MekanismFluids.BRINE.asStack(1));
        products[1] = Product.of(MekanismFluids.LITHIUM.asStack(1));
        products[2] = Product.of(MekanismChemicals.LITHIUM.asStack(1));
    }

    private void refresh() {
        if (index == null || index.obsolete() || recipeManager != level.getRecipeManager()) {
            recipeManager = level.getRecipeManager();
            index = DistillationRoutes.get(recipeManager);
            replan = true;
        }
        if (!replan) return;
        candidates = index.from(input);
        for (int i = 0; i < SLOTS; i++) plans[i] = DistillationRoutes.find(candidates, products[i]);
        Arrays.fill(progress, 0);
        replan = false;
    }

    boolean accepts(FluidStack stack) {
        if (stack.isEmpty()) return false;
        refresh();
        if (FluidStack.isSameFluidSameComponents(input, stack)) return !candidates.isEmpty();
        return amount == 0 && !index.from(stack).isEmpty();
    }

    void setInput(FluidStack stack) {
        if (!FluidStack.isSameFluidSameComponents(input, stack)) {
            input = stack.copyWithAmount(1);
            replan = true;
        }
    }

    boolean select(int slot, Product target) {
        if (slot < 0 || slot >= SLOTS || stored[slot] != 0 || !valid()) return false;
        refresh();
        Route route = DistillationRoutes.find(candidates, target);
        if (route == null && !target.empty()) return false;
        products[slot] = route == null ? Product.EMPTY : route.product();
        plans[slot] = route;
        progress[slot] = 0;
        enabled = route == null ? enabled & ~(1 << slot) : enabled | 1 << slot;
        active &= ~(1 << slot);
        for (var pos : shape.ports()) {
            if (level.getBlockState(pos).getValue(Distillation.MODE) == slot + 2) syncPort(pos);
        }
        setChanged();
        return true;
    }

    private void syncPort(BlockPos pos) {
        ports.remove(pos);
        var state = level.getBlockState(pos);
        int slot = state.getValue(Distillation.MODE) - 2;
        boolean gas = slot >= 0 && products[slot].gas();
        if (state.getValue(Distillation.GAS) != gas) level.setBlockAndUpdate(pos, state.setValue(Distillation.GAS, gas));
        level.invalidateCapabilities(pos);
    }

    public static FluidStack fluid(int kind, int amount) {
        return switch (kind) {
            case 0 -> new FluidStack(Fluids.WATER, amount);
            case 1 -> MekanismFluids.BRINE.asStack(amount);
            case 2 -> MekanismFluids.LITHIUM.asStack(amount);
            default -> FluidStack.EMPTY;
        };
    }

    public void changed(BlockPos pos) {
        if (shape != null && shape.contains(pos)) dirty = true;
    }
    @Override public boolean covers(BlockPos pos) { return valid() && shape.contains(pos); }

    public boolean owns(BlockPos pos) { return shape != null && shape.ports().contains(pos); }
    boolean bound(BlockPos pos, TowerPort port) { return ports.get(pos) == port && valid(); }

    boolean valid() {
        return !dirty && !isRemoved() && shape != null && level.hasChunksAt(origin, origin.offset(6, 0, 6));
    }

    TowerPort port(BlockPos pos, int mode) {
        TowerPort port = ports.get(pos);
        if (port == null || port.mode != mode) {
            port = new TowerPort(this, pos.immutable(), mode);
            ports.put(pos.immutable(), port);
        }
        return port;
    }

    private InteriorUpdates index() { return ((InteriorUpdates.Access) level).armory$interiorUpdates(); }

    private void detach() {
        if (shape == null) return;
        var old = shape;
        shape = null;
        layers = 0;
        active = 0;
        ports.clear();
        index().watchTower(this, old.min(), false);
        for (var pos : old.ports()) level.invalidateCapabilities(pos);
    }

    @Override public void setRemoved() {
        detach();
        super.setRemoved();
    }

    @Override public void onChunkUnloaded() {
        detach();
        super.onChunkUnloaded();
    }

    @Override public void writeDiagnostics(CompoundTag out) {
        boolean planned = false, fuel = false, power = false, space = false;
        for (int bits = enabled; bits != 0; bits &= bits - 1) {
            int i = Integer.numberOfTrailingZeros(bits);
            var route = plans[i];
            if (route == null) continue;
            planned = true;
            if (tankCapacity() - stored[i] < route.output()) continue;
            space = true;
            fuel |= amount >= route.input();
            power |= energy / JOULES >= route.work();
        }
        int status = active != 0 ? 8 : enabled == 0 ? 1 : amount == 0 ? 2 : !planned ? 0
              : !space ? 7 : !fuel ? 2 : !power ? 6 : 0;
        writeDiagnostics(out, status, enabled != 0, space ? power : energy >= JOULES, space ? fuel : amount > 0);
    }

    @Override protected boolean processingVisual() { return layers > 0 && (visual & 1) != 0; }

    void tick() {
        if (dirty || (shape == null ? --retry <= 0 : !valid())) {
            detach();
            retry = 20;
            shape = TowerShape.find(level, worldPosition, getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
            if (shape != null && !bindInventory(shape.min(), shape.min().offset(6, shape.layers() + 1, 6))) shape = null;
            dirty = false;
            if (shape != null) {
                origin = shape.min();
                layers = shape.layers();
                index().watchTower(this, origin, true);
                for (var pos : shape.ports()) syncPort(pos);
            }
            lastVisual = -1;
        }
        active = 0;
        if (shape != null) refresh();
        if (shape != null && enabled != 0 && energy >= JOULES && amount > 0) process(shape.weight() * WORK_PER_TRAY);
        if (active != 0) pulseField();
        if (lastVisual == -1 || --syncDelay <= 0) {
            syncDelay = 5;
            // Quantize liquid levels to avoid syncing on every individual mB.
            int first = -1, second = -1;
            for (int i = 0; i < SLOTS; i++) {
                if (stored[i] == 0 || products[i].gas()) continue;
                if (first < 0) first = i;
                else { second = i; break; }
            }
            var liquid = active == 0 ? input : plans[31 - Integer.numberOfLeadingZeros(active)].condensate();
            var a = first < 0 ? FluidStack.EMPTY : products[first].fluid();
            var b = second < 0 ? FluidStack.EMPTY : products[second].fluid();
            visual = (active == 0 ? 0 : 1) | (levelOf(first) << 1) | (levelOf(second) << 8);
            if (visual != lastVisual || visualInput != input || lower != a || upper != b || condensate != liquid) {
                visualInput = input;
                lower = a;
                upper = b;
                condensate = liquid;
                lastVisual = visual;
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
            }
        }
    }

    private int levelOf(int i) { return i < 0 ? 0 : fillPercent(stored[i]); }

    // Reserve only tray time across ticks. Charge complete batches atomically, never draw intermediates from outputs.
    private void process(int budget) {
        int remaining = budget;
        int first = cursor;
        for (int pass = 0; pass < SLOTS && remaining > 0; pass++) {
            int available = 0;
            for (int bits = enabled; bits != 0; bits &= bits - 1) {
                int i = Integer.numberOfTrailingZeros(bits);
                var route = plans[i];
                if (route != null && amount >= route.input() && energy / JOULES >= route.work()
                      && tankCapacity() - stored[i] >= route.output()) available |= 1 << i;
            }
            if (available == 0) break;
            int share = Math.max(1, remaining / Integer.bitCount(available));
            int before = remaining;
            for (int j = 0; j < SLOTS && remaining > 0; j++) {
                int i = (first + j) % SLOTS;
                if ((available & 1 << i) == 0) continue;
                Route route = plans[i];
                int limit = Math.min((tankCapacity() - stored[i]) / route.output(),
                      Math.min(amount / route.input(), energy / JOULES / route.work()));
                if (limit == 0) continue;
                int allocated = Math.min(Math.min(remaining, share), limit * route.work() - progress[i]);
                remaining -= allocated;
                progress[i] += allocated;
                int batches = progress[i] / route.work();
                progress[i] %= route.work();
                stored[i] += batches * route.output();
                amount -= batches * route.input();
                energy -= batches * route.work() * JOULES;
                active |= 1 << i;
            }
            if (before == remaining) break;
        }
        if (active != 0) {
            int next = enabled & ~((1 << (first + 1)) - 1);
            cursor = Integer.numberOfTrailingZeros(next != 0 ? next : enabled);
            setChanged();
        }
    }

    @Override protected void writeTanks(ProcessingCache target, CompoundTag settings) {
        target.getFluidTanks(null).getFirst().setStack(input.copyWithAmount(amount));
        settings.remove("Amount");
        settings.remove("Outputs");
        for (int i = 0; i < SLOTS; i++) {
            target.getFluidTanks(null).get(i + 1).setStack(products[i].fluid().copyWithAmount(stored[i]));
            target.getChemicalTanks(null).get(i).setStack(products[i].chemical().copyWithAmount(stored[i]));
        }
    }

    @Override protected void readTanks(ProcessingCache source, CompoundTag settings, HolderLookup.Provider lookup) {
        var feed = source.getFluidTanks(null).getFirst().getFluid();
        settings.putInt("Amount", feed.getAmount());
        int[] outputs = new int[SLOTS];
        for (int i = 0; i < SLOTS; i++) {
            outputs[i] = source.getFluidTanks(null).get(i + 1).getFluidAmount()
                  + Math.toIntExact(source.getChemicalTanks(null).get(i).getStored());
        }
        settings.putIntArray("Outputs", outputs);
    }

    @Override protected void writeProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        tag.putInt("Enabled", enabled);
        tag.putInt("Cursor", cursor);
        tag.putInt("Energy", energy);
        // Preserve the original three input codes. Other fluids include their complete component patch.
        int code = -1;
        for (int i = 0; i < 3; i++) if (FluidStack.isSameFluidSameComponents(fluid(i, 1), input)) code = i;
        tag.putInt("Feed", code);
        if (code < 0) tag.put("InputFluid", input.save(lookup));
        tag.putInt("Amount", amount);
        tag.putIntArray("Outputs", stored.clone());
        var selections = new net.minecraft.nbt.ListTag();
        for (var product : products) selections.add(product.save(lookup));
        tag.put("Products", selections);
    }

    @Override protected void readProcess(CompoundTag tag, HolderLookup.Provider lookup) {
        if (tag.contains("Visual")) {
            visual = tag.getInt("Visual");
            layers = tag.getInt("Layers");
            origin = BlockPos.of(tag.getLong("Origin"));
            visualInput = FluidStack.parseOptional(lookup, tag.getCompound("In"));
            condensate = FluidStack.parseOptional(lookup, tag.getCompound("Condensate"));
            lower = FluidStack.parseOptional(lookup, tag.getCompound("Lower"));
            upper = FluidStack.parseOptional(lookup, tag.getCompound("Upper"));
            return;
        }
        enabled = tag.contains("Enabled") ? tag.getInt("Enabled") & ((1 << SLOTS) - 1) : 1;
        cursor = Math.floorMod(tag.getInt("Cursor"), SLOTS);
        energy = Math.clamp(tag.getInt("Energy"), 0, POWER + MAX_TANK);
        int code = tag.getInt("Feed");
        input = code == -1 ? FluidStack.parseOptional(lookup, tag.getCompound("InputFluid")) : fluid(code, 1);
        amount = input.isEmpty() ? 0 : Math.clamp(tag.getInt("Amount"), 0, MAX_TANK);
        int[] stocks = tag.getIntArray("Outputs");
        var selections = tag.getList("Products", net.minecraft.nbt.Tag.TAG_COMPOUND);
        defaults();
        for (int i = 0; i < SLOTS; i++) {
            if (i < selections.size()) products[i] = Product.load(lookup, selections.getCompound(i));
            stored[i] = i < stocks.length && !products[i].empty() ? Math.clamp(stocks[i], 0, MAX_TANK) : 0;
            if (products[i].empty()) enabled &= ~(1 << i);
        }
        dirty = replan = true;
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider lookup) {
        var tag = super.getUpdateTag(lookup);
        tag.putLong("Origin", origin.asLong());
        tag.putInt("Layers", layers);
        tag.putInt("Visual", visual);
        tag.put("In", visualInput.saveOptional(lookup));
        tag.put("Condensate", condensate.saveOptional(lookup));
        tag.put("Lower", lower.saveOptional(lookup));
        tag.put("Upper", upper.saveOptional(lookup));
        return tag;
    }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
