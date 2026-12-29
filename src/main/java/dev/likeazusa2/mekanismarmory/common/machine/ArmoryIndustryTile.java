package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRecipes;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.IContentsListener;
import mekanism.api.RelativeSide;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.capabilities.energy.MachineEnergyContainer;
import mekanism.common.capabilities.holder.energy.EnergyContainerHelper;
import mekanism.common.capabilities.holder.energy.IEnergyContainerHolder;
import mekanism.common.capabilities.holder.slot.IInventorySlotHolder;
import mekanism.common.capabilities.holder.slot.InventorySlotHelper;
import mekanism.common.inventory.container.MekanismContainer;
import mekanism.common.inventory.container.sync.SyncableByteArray;
import mekanism.common.inventory.container.sync.SyncableInt;
import mekanism.common.inventory.container.sync.SyncableItemStack;
import mekanism.common.inventory.slot.EnergyInventorySlot;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.component.TileComponentEjector;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.util.MekanismUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Native Mek machine shell with deferred material consumption and persisted operation plans. */
public abstract class ArmoryIndustryTile extends TileEntityConfigurableMachine {
    public enum Status {
        IDLE, MISSING_MATERIALS, ENERGY, OUTPUT_BLOCKED, REDSTONE, WORKING,
        NO_MAGAZINE, MULTIPLE_MAGAZINES, MAGAZINE_FULL, MAGAZINE_EMPTY, NO_ROUNDS, AMMO_MISMATCH;

        public String key() {
            return "gui.mekanismarmory.industry.status." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    // These are initialized by the native base constructor through getInitial*; no field initializers.
    private MachineEnergyContainer<ArmoryIndustryTile> energy;
    private List<InputInventorySlot> inputs;
    private List<OutputInventorySlot> outputs;
    private EnergyInventorySlot energySlot;
    private ResourceLocation program;
    private ArmoryIndustryJob job;
    private int progress;
    private int syncedRequiredTicks;
    private Status status = Status.IDLE;
    private boolean completing;
    private ArmoryIndustryRecipe jobRecipe;
    private final ItemStack[] plannedOutputs = {ItemStack.EMPTY, ItemStack.EMPTY};
    private int plannedBaseTicks;

    protected ArmoryIndustryTile(Holder<Block> block, BlockPos pos, BlockState state) {
        super(block, pos, state);
        var itemConfig = configComponent.setupItemIOConfig(new ArrayList<>(inputs), new ArrayList<>(outputs), energySlot, false);
        itemConfig.setDataType(DataType.INPUT, RelativeSide.LEFT);
        itemConfig.setDataType(DataType.INPUT, RelativeSide.TOP);
        itemConfig.setDataType(DataType.OUTPUT, RelativeSide.RIGHT);
        itemConfig.setDataType(DataType.OUTPUT, RelativeSide.BOTTOM);
        itemConfig.setDataType(DataType.ENERGY, RelativeSide.BACK);
        var energyConfig = configComponent.setupInputConfig(TransmissionType.ENERGY, energy);
        for (RelativeSide side : RelativeSide.values()) {
            energyConfig.setDataType(DataType.INPUT, side);
        }
        ejectorComponent = new TileComponentEjector(this);
        ejectorComponent.setOutputData(configComponent, TransmissionType.ITEM);
    }

    public abstract ArmoryIndustryMachine machine();

    @Override
    protected IEnergyContainerHolder getInitialEnergyContainers(IContentsListener listener) {
        var builder = EnergyContainerHelper.forSideWithConfig(this);
        builder.addContainer(energy = MachineEnergyContainer.input(this, listener));
        return builder.build();
    }

    @Override
    protected IInventorySlotHolder getInitialInventory(IContentsListener listener) {
        var builder = InventorySlotHelper.forSideWithConfig(this);
        inputs = new ArrayList<>();
        outputs = new ArrayList<>();
        for (int i = 0; i < machine().inputs; i++) {
            int x = machine() == ArmoryIndustryMachine.PRECISION ? 48 : 28 + 18 * (i % 3);
            int y = machine() == ArmoryIndustryMachine.PRECISION ? 60 : 50 + 20 * (i / 3);
            InputInventorySlot slot = new InputInventorySlot(stack -> true, this::acceptsInput, () -> {
                listener.onContentsChanged();
                if (!completing && job != null && !job.validInputs(inputs)) {
                    resetJob();
                }
            }, x, y) {
                @Override
                public boolean isItemValidForInsertion(ItemStack stack, AutomationType automation) {
                    // Pipes cannot extract from these slots to resolve a conflict. Leave manual edits and stored stacks intact.
                    if (automation == AutomationType.EXTERNAL && magazineProgram() && ArmoryMagazineOperations.isMagazine(stack)) {
                        for (var input : inputs) {
                            if (ArmoryMagazineOperations.isMagazine(input.getStack())) return false;
                        }
                    }
                    return super.isItemValidForInsertion(stack, automation);
                }
            };
            inputs.add(builder.addSlot(slot));
        }
        for (int i = 0; i < machine().outputs; i++) {
            outputs.add(builder.addSlot(OutputInventorySlot.at(listener, 118 + 20 * i, 60)));
        }
        energySlot = builder.addSlot(EnergyInventorySlot.fillOrConvert(energy, this::getLevel, listener, 12, 94));
        return builder.build();
    }

    private boolean acceptsInput(ItemStack stack) {
        if (level == null) {
            return false;
        }
        if (machine() == ArmoryIndustryMachine.ASSEMBLER && (ArmoryMagazineOperations.isMagazine(stack) || ArmoryMagazineOperations.isRound(stack))) return true;
        // Automation probes slots frequently. Alphabetical order is only needed for the picker.
        for (var holder : level.getRecipeManager().getAllRecipesFor(ArmoryIndustryRecipes.TYPE.get())) {
            if (holder.value().machine() != machine()) continue;
            for (var input : holder.value().inputs()) if (input.ingredient().test(stack)) return true;
        }
        return false;
    }

    public List<RecipeHolder<ArmoryIndustryRecipe>> recipes() {
        return level == null ? List.of() : level.getRecipeManager().getAllRecipesFor(ArmoryIndustryRecipes.TYPE.get()).stream()
              .filter(holder -> holder.value().machine() == machine()).sorted(Comparator.comparing(holder -> holder.id().toString())).toList();
    }

    public List<ResourceLocation> programs() {
        List<ResourceLocation> result = new ArrayList<>(recipes().stream().map(RecipeHolder::id).toList());
        if (machine() == ArmoryIndustryMachine.ASSEMBLER) {
            result.add(ArmoryMagazineOperations.FILL);
            result.add(ArmoryMagazineOperations.UNLOAD);
        }
        return result;
    }

    public ResourceLocation program() {
        return program == null ? machine().defaultProgram : program;
    }

    public void selectProgram(ResourceLocation value) {
        if (!hasProgram(value)) {
            throw new IllegalArgumentException("Unknown program for this industrial machine: " + value);
        }
        if (!program().equals(value)) {
            program = value;
            resetJob();
            markForSave();
        }
    }

    public void cycleProgram(int direction) {
        List<ResourceLocation> choices = programs();
        if (!choices.isEmpty()) {
            selectProgram(choices.get(Math.floorMod(choices.indexOf(program()) + direction, choices.size())));
        }
    }

    public ArmoryIndustryRecipe recipe(ResourceLocation id) {
        if (level == null) return null;
        RecipeHolder<?> holder = level.getRecipeManager().byKey(id).orElse(null);
        return holder != null && holder.value() instanceof ArmoryIndustryRecipe recipe && recipe.machine() == machine() ? recipe : null;
    }

    public ArmoryIndustryRecipe selectedRecipe() {
        return recipe(program());
    }

    boolean hasProgram(ResourceLocation id) {
        return magazineProgram(id) || recipe(id) != null;
    }

    private boolean magazineProgram(ResourceLocation id) {
        return machine() == ArmoryIndustryMachine.ASSEMBLER &&
              (id.equals(ArmoryMagazineOperations.FILL) || id.equals(ArmoryMagazineOperations.UNLOAD));
    }

    public boolean magazineProgram() {
        return magazineProgram(program());
    }

    public ItemStack plannedOutput(int index) {
        if (level != null && level.isClientSide) return plannedOutputs[index];
        return job == null || !magazineProgram() ? ItemStack.EMPTY : job.outputs().get(index);
    }

    public int plannedBaseTicks() {
        if (level != null && level.isClientSide) return plannedBaseTicks;
        return job == null || !magazineProgram() ? 0 : job.ticks();
    }

    private final RecipeInput view = new RecipeInput() {
        @Override public int size() { return inputs.size(); }
        @Override public ItemStack getItem(int slot) { return inputs.get(slot).getStack(); }
    };

    public RecipeInput inputView() {
        return view;
    }

    private ArmoryIndustryJob createRecipeJob() {
        ArmoryIndustryRecipe recipe = selectedRecipe();
        if (recipe == null) {
            return null;
        }
        int[] consumed = recipe.consumption(inputView());
        if (consumed == null) {
            return null;
        }
        List<ItemStack> materials = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            materials.add(consumed[i] == 0 ? ItemStack.EMPTY : inputs.get(i).getStack().copyWithCount(consumed[i]));
        }
        List<ItemStack> results = new ArrayList<>();
        results.add(recipe.result().copy());
        while (results.size() < outputs.size()) {
            results.add(ItemStack.EMPTY);
        }
        jobRecipe = recipe;
        return new ArmoryIndustryJob(program(), recipe.ticks(), materials, results);
    }

    private boolean validJob() {
        if (job == null || !job.program().equals(program()) || job.outputs().size() != outputs.size() || !job.validInputs(inputs)) {
            return false;
        }
        // Live inputs can grow during an operation. Only the frozen batch is paid for.
        if (magazineProgram()) return true;
        ArmoryIndustryRecipe current = selectedRecipe();
        if (current == null) return false;
        if (jobRecipe == current) return true;
        // On load or a data pack refresh, revalidate against the original reservation, not later surplus.
        RecipeInput reserved = new RecipeInput() {
            @Override public int size() { return job.ingredients().size(); }
            @Override public ItemStack getItem(int slot) { return job.ingredients().get(slot); }
        };
        int[] consumed = current.consumption(reserved);
        if (consumed == null || current.ticks() != job.ticks() || !ItemStack.matches(current.result(), job.outputs().getFirst())) return false;
        for (int i = 0; i < consumed.length; i++) if (consumed[i] != reserved.getItem(i).getCount()) return false;
        for (int i = 1; i < job.outputs().size(); i++) if (!job.outputs().get(i).isEmpty()) return false;
        jobRecipe = current;
        return true;
    }

    private void resetJob() {
        job = null;
        jobRecipe = null;
        progress = 0;
        syncedRequiredTicks = operationTicks();
        markForSave();
    }

    private int operationTicks() {
        ArmoryIndustryRecipe recipe = job == null ? selectedRecipe() : null;
        int base = job != null ? job.ticks() : recipe == null ? 0 : recipe.ticks();
        return base == 0 ? 0 : Math.max(1, MekanismUtils.getTicks(this, base));
    }

    @Override
    protected void onUpdateClient() {
        super.onUpdateClient();
        if (status == Status.WORKING) {
            progress = Math.min(progress + 1, syncedRequiredTicks);
        }
    }

    @Override
    protected boolean onUpdateServer() {
        boolean update = super.onUpdateServer();
        Status previousStatus = status;
        energySlot.fillContainerOrConvert();
        if (job != null && !validJob()) {
            resetJob();
        }
        Status waiting = Status.MISSING_MATERIALS;
        if (job == null) {
            if (magazineProgram()) {
                var plan = ArmoryMagazineOperations.evaluate(program(), inputs);
                job = plan.job();
                waiting = plan.issue();
            } else if (!view.isEmpty()) {
                job = createRecipeJob();
            }
            if (job != null) {
                markForSave();
            }
        }
        syncedRequiredTicks = operationTicks();
        if (job == null) {
            status = waiting;
        } else if (!canFunction()) {
            status = Status.REDSTONE;
        } else if (!outputFits(job)) {
            status = Status.OUTPUT_BLOCKED;
        } else if (energy.extract(energy.getEnergyPerTick(), Action.SIMULATE, AutomationType.INTERNAL) < energy.getEnergyPerTick()) {
            status = Status.ENERGY;
        } else {
            status = Status.WORKING;
            energy.extract(energy.getEnergyPerTick(), Action.EXECUTE, AutomationType.INTERNAL);
            progress++;
            if (progress >= syncedRequiredTicks) {
                completeJob();
            }
            markForSave();
        }
        setActive(status == Status.WORKING);
        return update || status != previousStatus || job != null && ticker % 4 == 0;
    }

    private boolean outputFits(ArmoryIndustryJob operation) {
        for (int i = 0; i < outputs.size(); i++) {
            ItemStack stack = operation.outputs().get(i);
            if (!stack.isEmpty() && !outputs.get(i).insertItem(stack, Action.SIMULATE, AutomationType.INTERNAL).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private void completeJob() {
        ArmoryIndustryJob operation = job;
        // All validation and capacity checks precede the first material mutation, on the server thread.
        if (!validJob() || !outputFits(operation)) {
            resetJob();
            return;
        }
        completing = true;
        try {
            for (int i = 0; i < inputs.size(); i++) {
                inputs.get(i).shrinkStack(operation.ingredients().get(i).getCount(), Action.EXECUTE);
            }
            for (int i = 0; i < outputs.size(); i++) {
                ItemStack stack = operation.outputs().get(i);
                if (!stack.isEmpty()) {
                    outputs.get(i).insertItem(stack, Action.EXECUTE, AutomationType.INTERNAL);
                }
            }
        } finally {
            completing = false;
            resetJob();
        }
        dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.completed(this, operation);
    }

    public MachineEnergyContainer<ArmoryIndustryTile> getEnergyContainer() {
        return energy;
    }

    public List<InputInventorySlot> inputSlots() {
        return List.copyOf(inputs);
    }

    public List<OutputInventorySlot> outputSlots() {
        return List.copyOf(outputs);
    }

    public int progress() {
        return progress;
    }

    public int requiredTicks() {
        return syncedRequiredTicks;
    }

    public double scaledProgress() {
        return Math.min(1, (double) progress / Math.max(1, syncedRequiredTicks));
    }

    public Status status() {
        return status;
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        builder.set(ArmoryIndustryData.PROGRAM, program());
    }

    @Override
    protected void applyImplicitComponents(BlockEntity.DataComponentInput input) {
        super.applyImplicitComponents(input);
        program = migrateSavedProgram(input.getOrDefault(ArmoryIndustryData.PROGRAM, machine().defaultProgram));
        resetJob();
    }

    private ResourceLocation migrateSavedProgram(ResourceLocation saved) {
        if (machine() == ArmoryIndustryMachine.ASSEMBLER && saved.getNamespace().equals("mekanismarmory")
              && (saved.getPath().equals("industry/assembly/magazine_armor_piercing")
              || saved.getPath().equals("industry/assembly/magazine_explosive"))) {
            return ResourceLocation.fromNamespaceAndPath("mekanismarmory", "industry/assembly/magazine_normal");
        }
        return saved;
    }

    @Override
    public void addContainerTrackers(MekanismContainer container) {
        super.addContainerTrackers(container);
        // Stable resource ids also work when a data pack reorders or removes programs.
        container.track(SyncableByteArray.create(() -> program().toString().getBytes(StandardCharsets.UTF_8),
              value -> program = ResourceLocation.parse(new String(value, StandardCharsets.UTF_8))));
        if (machine() == ArmoryIndustryMachine.ASSEMBLER) {
            container.track(SyncableInt.create(this::plannedBaseTicks, value -> plannedBaseTicks = value));
            for (int i = 0; i < plannedOutputs.length; i++) {
                int index = i;
                container.track(SyncableItemStack.create(() -> plannedOutput(index), value -> plannedOutputs[index] = value));
            }
        }
        container.track(SyncableInt.create(this::progress, value -> progress = value));
        container.track(SyncableInt.create(this::requiredTicks, value -> syncedRequiredTicks = value));
        container.track(SyncableInt.create(() -> status.ordinal(), value -> status = Status.values()[value]));
    }

    @Override
    public void writeSustainedData(HolderLookup.Provider registries, CompoundTag tag) {
        super.writeSustainedData(registries, tag);
        tag.putString("industry_program", program().toString());
    }

    @Override
    public void readSustainedData(HolderLookup.Provider registries, CompoundTag tag) {
        super.readSustainedData(registries, tag);
        if (tag.contains("industry_program")) {
            program = migrateSavedProgram(ResourceLocation.parse(tag.getString("industry_program")));
        }
    }

    @Override
    public void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("industry_progress", progress);
        if (job != null) {
            tag.put("industry_job", job.save(registries));
        }
    }

    @Override
    public void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        jobRecipe = null;
        progress = Math.max(0, tag.getInt("industry_progress"));
        job = tag.contains("industry_job") ? ArmoryIndustryJob.load(registries, tag.getCompound("industry_job")) : null;
        if (job == null || !job.program().equals(migrateSavedProgram(job.program()))) {
            // Retired recipes have different operation plans. Inputs have not been debited yet.
            resetJob();
        }
    }

    @Override
    public CompoundTag getReducedUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getReducedUpdateTag(registries);
        tag.putInt("industry_progress", progress);
        tag.putInt("industry_required", syncedRequiredTicks);
        tag.putInt("industry_status", status.ordinal());
        return tag;
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.handleUpdateTag(tag, registries);
        progress = tag.getInt("industry_progress");
        syncedRequiredTicks = Math.max(0, tag.getInt("industry_required"));
        status = Status.values()[tag.getInt("industry_status")];
    }
}
