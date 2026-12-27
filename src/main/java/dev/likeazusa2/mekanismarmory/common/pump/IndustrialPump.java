package dev.likeazusa2.mekanismarmory.common.pump;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.IConfigurable;
import mekanism.api.IContentsListener;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.api.math.MathUtils;
import mekanism.common.MekanismLang;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.capabilities.energy.MachineEnergyContainer;
import mekanism.common.capabilities.fluid.BasicFluidTank;
import mekanism.common.capabilities.holder.energy.EnergyContainerHelper;
import mekanism.common.capabilities.holder.energy.IEnergyContainerHolder;
import mekanism.common.capabilities.holder.fluid.FluidTankHelper;
import mekanism.common.capabilities.holder.fluid.IFluidTankHolder;
import mekanism.common.capabilities.holder.slot.IInventorySlotHolder;
import mekanism.common.capabilities.holder.slot.InventorySlotHelper;
import mekanism.common.config.MekanismConfig;
import mekanism.common.inventory.container.MekanismContainer;
import mekanism.common.inventory.container.sync.SyncableFluidStack;
import mekanism.common.inventory.container.sync.SyncableLong;
import mekanism.common.inventory.slot.EnergyInventorySlot;
import mekanism.common.inventory.slot.FluidInventorySlot;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.interfaces.IRedstoneControl.RedstoneControl;
import mekanism.common.util.MekanismUtils;
import mekanism.common.util.UpgradeUtils;
import mekanism.common.util.VoxelShapeUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

public final class IndustrialPump extends TileEntityMekanism implements IConfigurable {
    private static final int BASE_BUCKETS = 256;
    public static final int CAPACITY = 12_800_000;
    private final PumpIntake intake;
    private BlockCapabilityCache<IFluidHandler, Direction> outlet;
    private FluidStack throughput = FluidStack.EMPTY;
    private FluidInventorySlot input;
    private OutputInventorySlot output;
    private EnergyInventorySlot battery;
    private MachineEnergyContainer<IndustrialPump> energy;
    private BasicFluidTank tank;
    private int buckets = BASE_BUCKETS;
    private long usage;
    private FluidStack window = FluidStack.EMPTY;
    private int windowDelay;

    public IndustrialPump(BlockPos pos, BlockState state) {
        super(ArmoryIndustryRegistration.INDUSTRIAL_PUMP, pos, state);
        intake = new PumpIntake(pos);
    }

    public static VoxelShape[] shapes() {
        VoxelShape[] shapes = new VoxelShape[4];
        VoxelShapeUtils.setShape(Shapes.or(Block.box(3, 0, 3, 13, 2.5, 13),
              Block.box(3.5, 2.5, 3.5, 12.5, 14.5, 12.5), Block.box(5, 14.5, 5, 11, 16, 11),
              Block.box(5.5, 5.5, 0, 10.5, 10.5, 4)), shapes);
        return shapes;
    }

    public static long baseUsage() {
        return MathUtils.multiplyClamped(MekanismConfig.usage.electricPump.get(), BASE_BUCKETS);
    }

    public static long baseStorage() {
        return MathUtils.multiplyClamped(MekanismConfig.storage.electricPump.get(), BASE_BUCKETS);
    }

    @Override
    protected IFluidTankHolder getInitialFluidTanks(IContentsListener listener) {
        var tanks = FluidTankHelper.forSide(facingSupplier);
        tank = BasicFluidTank.output(CAPACITY, listener);
        tanks.addTank(tank, RelativeSide.TOP);
        return tanks.build();
    }

    @Override
    protected IEnergyContainerHolder getInitialEnergyContainers(IContentsListener listener) {
        var containers = EnergyContainerHelper.forSide(facingSupplier);
        energy = MachineEnergyContainer.input(this, listener);
        containers.addContainer(energy, RelativeSide.FRONT, RelativeSide.BACK, RelativeSide.LEFT, RelativeSide.RIGHT);
        return containers.build();
    }

    @Override
    protected IInventorySlotHolder getInitialInventory(IContentsListener listener) {
        var slots = InventorySlotHelper.forSide(facingSupplier);
        input = FluidInventorySlot.drain(tank, listener, 28, 20);
        output = OutputInventorySlot.at(listener, 28, 51);
        battery = EnergyInventorySlot.fillOrConvert(energy, this::getLevel, listener, 143, 35);
        slots.addSlot(input, RelativeSide.TOP);
        slots.addSlot(output, RelativeSide.BOTTOM);
        slots.addSlot(battery, RelativeSide.BACK);
        return slots.build();
    }

    @Override
    public void recalculateUpgrades(Upgrade upgrade) {
        super.recalculateUpgrades(upgrade);
        if (upgrade == Upgrade.SPEED) {
            buckets = Math.min(2_560, MekanismUtils.getOperationsPerTick(this, 1, BASE_BUCKETS));
        }
    }

    // Round the actual batch up once, including a lone finite source. Avoid multiplying a long config by the batch size.
    private long cost(int count) {
        long full = energy.getEnergyPerTick();
        return full / buckets * count + (full % buckets * count + buckets - 1) / buckets;
    }

    private int affordable() {
        long stored = energy.getEnergy();
        if (stored >= energy.getEnergyPerTick()) return buckets;
        if (stored < cost(1)) return 0;
        int min = 1, max = buckets;
        while (min + 1 < max) {
            int mid = (min + max) / 2;
            if (cost(mid) <= stored) min = mid;
            else max = mid;
        }
        return min;
    }

    @Override
    protected boolean onUpdateServer() {
        boolean sync = super.onUpdateServer();
        if (!battery.isEmpty()) battery.fillContainerOrConvert();
        if (!input.isEmpty() && !tank.isEmpty()) input.drainTank(output);
        usage = 0;
        if (canFunction() && tank.getNeeded() > 0) {
            int limit = affordable();
            if (limit > 0) {
                int count = intake.collect((ServerLevel) level, tank, limit, upgradeComponent.isUpgradeInstalled(Upgrade.FILTER));
                if (count > 0) usage = energy.extract(cost(count), Action.EXECUTE, AutomationType.INTERNAL);
            }
        }
        throughput = eject();
        // Only track visible pixels for bystanders. An open menu gets exact container values from Mekanism.
        if (windowDelay > 0) windowDelay--;
        else {
            FluidStack next = gauge();
            if (window != next) {
                window = next;
                windowDelay = 4;
                sync = true;
            }
        }
        return sync;
    }

    // There is exactly one destination. Commit one fill and debit only what the receiver accepted.
    private FluidStack eject() {
        if (tank.isEmpty()) return FluidStack.EMPTY;
        if (outlet == null) outlet = Capabilities.FLUID.createCache((ServerLevel) level, worldPosition.above(), Direction.DOWN);
        IFluidHandler handler = outlet.getCapability();
        if (handler == null) return FluidStack.EMPTY;
        int offer = Math.min(buckets * 1_000, tank.getFluidAmount());
        FluidStack sent = tank.getFluid().copyWithAmount(offer);
        int accepted = Math.min(offer, handler.fill(sent, IFluidHandler.FluidAction.EXECUTE));
        if (accepted <= 0) return FluidStack.EMPTY;
        tank.shrinkStack(accepted, Action.EXECUTE);
        // Keep the readout meaningful even when a fast pipe empties the pump every tick.
        if (!tank.isEmpty()) return FluidStack.EMPTY;
        sent.setAmount(accepted);
        return sent;
    }

    private FluidStack gauge() {
        if (tank.isEmpty()) return FluidStack.EMPTY;
        int pixels = (tank.getFluidAmount() * 12 + CAPACITY - 1) / CAPACITY;
        return window.getAmount() == pixels && tank.isFluidEqual(window) ? window : tank.getFluid().copyWithAmount(pixels);
    }

    @Override
    public CompoundTag getReducedUpdateTag(Provider provider) {
        CompoundTag tag = super.getReducedUpdateTag(provider);
        tag.put("Window", gauge().saveOptional(provider));
        return tag;
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, Provider provider) {
        super.handleUpdateTag(tag, provider);
        window = FluidStack.parseOptional(provider, tag.getCompound("Window"));
    }

    @Override
    public void addContainerTrackers(MekanismContainer menu) {
        super.addContainerTrackers(menu);
        menu.track(SyncableFluidStack.create(this::throughput, value -> throughput = value));
        menu.track(SyncableLong.create(this::usage, value -> usage = value));
    }

    public FluidStack throughput() { return throughput; }
    public long usage() { return usage; }
    public BasicFluidTank tank() { return tank; }
    public MachineEnergyContainer<IndustrialPump> energy() { return energy; }
    public FluidStack window() { return window; }

    @Override
    public void saveAdditional(CompoundTag tag, Provider provider) {
        super.saveAdditional(tag, provider);
        intake.save(tag, provider);
    }

    @Override
    public void loadAdditional(CompoundTag tag, Provider provider) {
        super.loadAdditional(tag, provider);
        intake.load(tag, provider);
    }

    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        tag.remove("Intake");
    }

    @Override
    public InteractionResult onSneakRightClick(Player player) {
        intake.reset();
        player.displayClientMessage(MekanismLang.PUMP_RESET.translate(), true);
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult onRightClick(Player player) { return InteractionResult.PASS; }

    @Override
    public boolean supportsMode(RedstoneControl mode) { return true; }

    @Override
    public int getRedstoneLevel() {
        return MekanismUtils.redstoneLevelFromContents(tank.getFluidAmount(), CAPACITY);
    }

    @Override
    protected boolean makesComparatorDirty(ContainerType<?, ?, ?> type) { return type == ContainerType.FLUID; }

    @Override
    public List<Component> getInfo(Upgrade upgrade) { return UpgradeUtils.getMultScaledInfo(this, upgrade); }
}
