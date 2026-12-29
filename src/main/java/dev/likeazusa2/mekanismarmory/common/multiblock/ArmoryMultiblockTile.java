package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.client.multiblock.IndustrialSounds;
import dev.likeazusa2.mekanismarmory.client.multiblock.LunarSounds;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import org.jetbrains.annotations.Nullable;

public final class ArmoryMultiblockTile extends TileEntityMultiblock<ArmoryMultiblockData> {
    @ContainerSync public int portMode;
    private byte coronaRoute;
    public int coronaRoute() { return coronaRoute; }
    public float previousEffect, effect;
    private float previousIgnition, visualIgnition;

    public float coronaIgnition(float partial) {
        return net.minecraft.util.Mth.lerp(partial, previousIgnition, visualIgnition) / ArmoryMultiblockData.CORONA_IGNITION_TICKS;
    }
    private LunarSounds lunarSounds;
    private IndustrialSounds industrialSounds;
    private InteriorUpdates.Watch interior;

    void watchInterior(@Nullable InteriorUpdates.Watch next) {
        if (java.util.Objects.equals(interior, next) || !(level instanceof ServerLevel server)) return;
        var updates = ((InteriorUpdates.Access) server).armory$interiorUpdates();
        if (interior != null) updates.register(interior, false);
        interior = next;
        if (next != null) updates.register(next, true);
    }

    @Override public void onChunkUnloaded() {
        watchInterior(null);
        super.onChunkUnloaded();
    }
    // Only touched on the client main thread. Loads and removals also cover chunk boundaries.
    private static int segmentRevision;
    private static final Direction[] SIDES = Direction.values();
    private int revision, links = -1;

    private void invalidateSegmentLinks() {
        if (level != null && level.isClientSide && getBlockState().getBlock() instanceof ArmoryStructureBlock block
              && block.part.role.segment()) segmentRevision++;
    }

    @Override public void onLoad() {
        super.onLoad();
        invalidateSegmentLinks();
    }

    @Override public void setRemoved() {
        watchInterior(null);
        if (industrialSounds != null) {
            industrialSounds.clear();
            industrialSounds = null;
        }
        invalidateSegmentLinks();
        super.setRemoved();
    }

    public int segmentLinks() {
        if (links < 0 || revision != segmentRevision) {
            links = 0;
            var neighbor = new BlockPos.MutableBlockPos();
            var block = getBlockState().getBlock();
            for (Direction dir : SIDES) {
                neighbor.setWithOffset(worldPosition, dir);
                if (level.hasChunkAt(neighbor) && level.getBlockState(neighbor).is(block)) links |= 1 << dir.ordinal();
            }
            revision = segmentRevision;
        }
        return links;
    }

    // A Corona has only eight valves. Allocate sided caches only for usable outputs.
    private static final ArmoryPortMode[] PORT_MODES = ArmoryPortMode.values();
    private Map<Direction, BlockEnergyCapabilityCache> energyTargets;
    private Map<Direction, BlockCapabilityCache<IChemicalHandler, @Nullable Direction>> chemicalTargets;

    public ArmoryMultiblockTile(Holder<Block> block, BlockPos pos, BlockState state) { super(block, pos, state); }

    @Override
    public void onNeighborChange(Block source, BlockPos pos) {
        // Native multiblocks invalidate on any empty interior neighbor, even a melting snow layer.
        if (!isRemote() && (source == Blocks.SNOW || source == Blocks.AIR)) {
            var current = level.getBlockState(pos);
            if (current.is(Blocks.SNOW) || source == Blocks.SNOW && current.isAir()) {
                updatePower();
                return;
            }
        }
        super.onNeighborChange(source, pos);
    }
    public MegastructureKind kind() { return ArmoryMegastructures.part(getBlockState()).family.kind; }
    public boolean isPort() { return ArmoryMegastructures.part(getBlockState()).role == StructurePart.PORT; }
    public ArmoryPortMode mode() { return PORT_MODES[portMode]; }
    @Override protected void onUpdateClient() {
        super.onUpdateClient();
        if (!isMaster() && industrialSounds == null && lunarSounds == null) return;
        previousEffect = effect;
        boolean lunar = isLunarArray();
        boolean active = isMaster() && getMultiblock().operating();
        // The array first energizes the emitters, then forms the horizon and its lensed disk.
        float step = lunar ? 1F / 44 : 0.08F;
        float target = active || lunar && isMaster() && getMultiblock().horizonOpen() ? 1F : 0F;
        var data = getMultiblock();
        if (data.kind == MegastructureKind.CORONA) {
            // The server normally confirms five ticks at once. Play those ticks continuously, never
            // predicting unpaid progress. Joining an already running machine should not replay ignition.
            previousIgnition = visualIgnition;
            int paid = data.ignitionTicks;
            if (paid - visualIgnition > 10 || paid < visualIgnition && (active || effect == 0)) {
                previousIgnition = visualIgnition = paid;
            } else if (active && paid > visualIgnition) {
                visualIgnition = Math.min(paid, visualIgnition + 1);
            }
            if (active && data.lastEnergy > 0) {
                target = Math.clamp(0.35F + 0.65F * data.lastEnergy / ArmoryMultiblockData.CORONA_RATE, 0.35F, 1F);
            }
        }
        effect += Math.clamp(target - effect, lunar ? -1F / 26 : -0.08F, step);
        boolean audible = isMaster() && getMultiblock().isFormed() && !getMultiblock().muted;
        if (!lunar && audible) {
            if (industrialSounds == null) industrialSounds = new IndustrialSounds(this, active);
            industrialSounds.update(active);
        } else if (industrialSounds != null) {
            industrialSounds.clear();
            industrialSounds = null;
        }
        if (lunar && audible) {
            if (lunarSounds == null) lunarSounds = new LunarSounds(this, active);
            lunarSounds.update(active);
        } else if (lunarSounds != null) {
            lunarSounds.clear();
            lunarSounds = null;
        }
    }

    public boolean isLunarArray() {
        var data = getMultiblock();
        return data.kind == MegastructureKind.CONDENSER && data.isFormed() && data.getBounds() != null
              && data.getBounds().height() == LunarArray.HEIGHT;
    }

    // Only the master may play the machine loop. A port's output flag is unrelated to production.
    @Override protected boolean canPlaySound() {
        return isMaster() && !getMultiblock().muted && getMultiblock().operating() && !isLunarArray();
    }

    @Override public ArmoryMultiblockData createMultiblock() { return new ArmoryMultiblockData(this, kind()); }
    @Override public MultiblockManager<ArmoryMultiblockData> getManager() { return ArmoryMegastructures.family(kind()).manager; }
    @Override public boolean canBeMaster() {
        var role = ArmoryMegastructures.part(getBlockState()).role;
        if (role != StructurePart.CASING && role != StructurePart.CONTROLLER) return false;
        var master = getMultiblock().shellMaster;
        return master == null ? role == StructurePart.CONTROLLER : worldPosition.equals(master);
    }
    @Override public boolean persists(ContainerType<?, ?, ?> type) {
        return type != ContainerType.ENERGY && type != ContainerType.CHEMICAL && super.persists(type);
    }
    @Override protected IEnergyContainerHolder getInitialEnergyContainers(IContentsListener listener) {
        return !isPort() ? null : ProxiedEnergyContainerHolder.create(
              side -> mode() == ArmoryPortMode.ENERGY_INPUT, side -> mode() == ArmoryPortMode.ENERGY_OUTPUT,
              side -> {
                  var data = getMultiblock();
                  if (!data.isFormed()) return List.of();
                  if (data.kind != MegastructureKind.CORONA) return data.getEnergyContainers(side);
                  return switch (mode()) {
                      case ENERGY_INPUT -> List.of(data.ignitionEnergy);
                      case ENERGY_OUTPUT -> List.of(data.energy);
                      default -> List.of();
                  };
              });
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
        setPortMode(mode, true);
    }

    // During placement the initial chunk update already includes the mode in getReducedUpdateTag.
    void setPortMode(ArmoryPortMode mode, boolean notifyClient) {
        if (!isPort() || !ArmoryPortMode.modes(kind()).contains(mode)) throw new IllegalArgumentException("Invalid port mode");
        portMode = mode.ordinal();
        setActive(mode == ArmoryPortMode.ENERGY_OUTPUT || mode == ArmoryPortMode.CHEMICAL_OUTPUT);
        invalidateCapabilitiesFull();
        markForSave();
        if (notifyClient) sendUpdatePacket();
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
            setPortMode(mode().next(kind()));
            player.displayClientMessage(Component.translatable("multiblock.mekanismarmory.port_mode",
                  mode().label(kind())), true);
        }
        return InteractionResult.SUCCESS;
    }
    public void addTargets(List<EnergyOutputTarget> energy, List<CapabilityOutputTarget<IChemicalHandler>> chemical, Direction side) {
        var modes = ArmoryPortMode.modes(kind());
        if (modes.contains(ArmoryPortMode.ENERGY_OUTPUT)) {
            if (energyTargets == null) energyTargets = new EnumMap<>(Direction.class);
            energy.add(new EnergyOutputTarget(energyTargets.computeIfAbsent(side, d -> BlockEnergyCapabilityCache.create(
                  (ServerLevel) level, worldPosition.relative(d), d.getOpposite())), () -> mode() == ArmoryPortMode.ENERGY_OUTPUT));
        }
        if (modes.contains(ArmoryPortMode.CHEMICAL_OUTPUT)) {
            if (chemicalTargets == null) chemicalTargets = new EnumMap<>(Direction.class);
            chemical.add(new CapabilityOutputTarget<>(chemicalTargets.computeIfAbsent(side, d -> Capabilities.CHEMICAL.createCache(
                  (ServerLevel) level, worldPosition.relative(d), d.getOpposite())), () -> mode() == ArmoryPortMode.CHEMICAL_OUTPUT));
        }
    }
    @Override public void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider); if (isPort()) tag.putInt("armory_port_mode", portMode);
    }
    @Override public CompoundTag getReducedUpdateTag(HolderLookup.Provider provider) {
        var tag = super.getReducedUpdateTag(provider);
        if (isPort()) tag.putInt("armory_port_mode", portMode);
        var role = ArmoryMegastructures.part(getBlockState()).role;
        if (CoronaTracks.routed(role)) tag.putByte("armory_track", CoronaTracks.route(getMultiblock(), worldPosition, role));
        return tag;
    }
    @Override public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        boolean sharedController = ArmoryMegastructures.part(getBlockState()).role == StructurePart.CONTROLLER && kind() == MegastructureKind.CONDENSER;
        boolean lunar = sharedController && isLunarArray();
        super.handleUpdateTag(tag, provider);
        boolean redraw = sharedController && lunar != isLunarArray();
        if (tag.contains("armory_track") && coronaRoute != tag.getByte("armory_track")) {
            coronaRoute = tag.getByte("armory_track");
            redraw = true;
        }
        if (redraw) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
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
        if (mode < 0 || mode >= PORT_MODES.length || !ArmoryPortMode.modes(kind()).contains(PORT_MODES[mode])) {
            throw new IllegalArgumentException("Invalid saved Armory port mode: " + mode);
        }
        portMode = mode;
    }
}
