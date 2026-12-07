package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import mekanism.api.IContentsListener;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.capabilities.holder.chemical.IChemicalTankHolder;
import mekanism.common.capabilities.holder.energy.IEnergyContainerHolder;
import mekanism.common.capabilities.holder.energy.ProxiedEnergyContainerHolder;
import mekanism.common.integration.energy.BlockEnergyCapabilityCache;
import mekanism.common.inventory.container.sync.dynamic.ContainerSync;
import mekanism.common.lib.multiblock.MultiblockData.CapabilityOutputTarget;
import mekanism.common.lib.multiblock.MultiblockData.EnergyOutputTarget;
import mekanism.common.lib.multiblock.MultiblockManager;
import mekanism.common.tile.prefab.TileEntityMultiblock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import org.jetbrains.annotations.Nullable;

public final class ArmoryMultiblockTile extends TileEntityMultiblock<ArmoryMultiblockData> {
    @ContainerSync public int portMode;
    public float previousEffect, effect;
    private final Map<Direction, BlockEnergyCapabilityCache> energyTargets = new EnumMap<>(Direction.class);
    private final Map<Direction, BlockCapabilityCache<IChemicalHandler, @Nullable Direction>> chemicalTargets = new EnumMap<>(Direction.class);

    public ArmoryMultiblockTile(Holder<Block> block, BlockPos pos, BlockState state) { super(block, pos, state); }
    public MegastructureKind kind() { return ArmoryMegastructures.part(getBlockState()).family.kind; }
    public boolean isPort() { return ArmoryMegastructures.part(getBlockState()).role == StructurePart.PORT; }
    public ArmoryPortMode mode() { return ArmoryPortMode.values()[portMode]; }
    @Override protected void onUpdateClient() {
        super.onUpdateClient();
        previousEffect = effect;
        var data = getMultiblock();
        boolean active = data.isFormed() && (data.status == ArmoryMultiblockData.Status.RUNNING.ordinal()
              || data.status == ArmoryMultiblockData.Status.IGNITING.ordinal());
        effect += Math.clamp((active ? 1F : 0F) - effect, -0.08F, 0.08F);
    }
    @Override public ArmoryMultiblockData createMultiblock() { return new ArmoryMultiblockData(this, kind()); }
    @Override public MultiblockManager<ArmoryMultiblockData> getManager() { return ArmoryMegastructures.family(kind()).manager; }
    @Override public boolean canBeMaster() { return ArmoryMegastructures.part(getBlockState()).role == StructurePart.CONTROLLER; }
    @Override public boolean persists(ContainerType<?, ?, ?> type) {
        return type != ContainerType.ENERGY && type != ContainerType.CHEMICAL && super.persists(type);
    }
    @Override protected IEnergyContainerHolder getInitialEnergyContainers(IContentsListener listener) {
        return !isPort() ? null : ProxiedEnergyContainerHolder.create(
              side -> mode() == ArmoryPortMode.ENERGY_INPUT, side -> mode() == ArmoryPortMode.ENERGY_OUTPUT,
              side -> getMultiblock().isFormed() ? getMultiblock().getEnergyContainers(side) : List.of());
    }
    @Override public IChemicalTankHolder getInitialChemicalTanks(IContentsListener listener) {
        if (!isPort()) return null;
        return side -> {
            var data = getMultiblock();
            if (!data.isFormed()) return List.of();
            if (side == null) return data.getChemicalTanks(null);
            return switch (mode()) {
                case PRIMARY_INPUT -> List.of(data.inputTank);
                case SECONDARY_INPUT -> List.of(data.secondaryTank);
                case CATALYST_INPUT, CHEMICAL_OUTPUT -> List.of(data.outputTank);
                default -> List.of();
            };
        };
    }
    public void setPortMode(ArmoryPortMode mode) {
        if (!isPort() || !ArmoryPortMode.modes(kind()).contains(mode)) throw new IllegalArgumentException("Invalid port mode");
        portMode = mode.ordinal();
        setActive(mode == ArmoryPortMode.ENERGY_OUTPUT || mode == ArmoryPortMode.CHEMICAL_OUTPUT);
        invalidateCapabilitiesFull(); markForSave(); sendUpdatePacket();
    }
    @Override public InteractionResult openGui(Player player) {
        return getMultiblock().isFormed() ? super.openGui(player) : InteractionResult.PASS;
    }
    @Override public InteractionResult onRightClick(Player player) {
        // Automatic structure validation still runs normally. Configurator probing is silent.
        return InteractionResult.PASS;
    }
    @Override public InteractionResult onSneakRightClick(Player player) {
        if (!getMultiblock().isFormed() || !isPort()) return InteractionResult.PASS;
        if (!isRemote()) {
            var modes = ArmoryPortMode.modes(kind());
            setPortMode(modes.get((modes.indexOf(mode()) + 1) % modes.size()));
            player.displayClientMessage(Component.translatable("multiblock.mekanismarmory.port_mode",
                  Component.translatable(mode().translationKey(kind()))), true);
        }
        return InteractionResult.SUCCESS;
    }
    public void addTargets(List<EnergyOutputTarget> energy, List<CapabilityOutputTarget<IChemicalHandler>> chemical, Direction side) {
        energy.add(new EnergyOutputTarget(energyTargets.computeIfAbsent(side, d -> BlockEnergyCapabilityCache.create(
              (ServerLevel) level, worldPosition.relative(d), d.getOpposite())), () -> mode() == ArmoryPortMode.ENERGY_OUTPUT));
        chemical.add(new CapabilityOutputTarget<>(chemicalTargets.computeIfAbsent(side, d -> Capabilities.CHEMICAL.createCache(
              (ServerLevel) level, worldPosition.relative(d), d.getOpposite())), () -> mode() == ArmoryPortMode.CHEMICAL_OUTPUT));
    }
    @Override public void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider); if (isPort()) tag.putInt("armory_port_mode", portMode);
    }
    @Override public CompoundTag getReducedUpdateTag(HolderLookup.Provider provider) {
        var tag = super.getReducedUpdateTag(provider);
        if (isPort()) tag.putInt("armory_port_mode", portMode);
        return tag;
    }
    @Override public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        super.handleUpdateTag(tag, provider);
        if (isPort() && tag.contains("armory_port_mode")) {
            int previous = portMode;
            portMode = tag.getInt("armory_port_mode");
            if (previous != portMode) {
                requestModelDataUpdate();
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }
    @Override public void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        int mode = tag.getInt("armory_port_mode");
        if (mode < 0 || mode >= ArmoryPortMode.values().length || !ArmoryPortMode.modes(kind()).contains(ArmoryPortMode.values()[mode])) {
            throw new IllegalArgumentException("Invalid saved Armory port mode: " + mode);
        }
        portMode = mode;
    }
}
