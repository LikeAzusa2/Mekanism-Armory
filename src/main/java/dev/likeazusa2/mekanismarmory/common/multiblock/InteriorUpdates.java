package dev.likeazusa2.mekanismarmory.common.multiblock;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Tower;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Cell;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.Rotor;
import java.util.ArrayList;
import java.util.List;
import mekanism.generators.common.block.BlockReactorGlass;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

/** Server-level index. The shell can be complete even when its interior fails validation. */
public final class InteriorUpdates {
    public interface Access {
        InteriorUpdates armory$interiorUpdates();
    }

    private final Long2ObjectOpenHashMap<List<Watch>> chunks = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<List<Tower>> towers = new Long2ObjectOpenHashMap<>();

    public void watchTower(Tower tower, BlockPos min, boolean add) {
        for (int x = min.getX() >> 4; x <= (min.getX() + 6) >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= (min.getZ() + 6) >> 4; z++) {
                long key = ChunkPos.asLong(x, z);
                if (add) towers.computeIfAbsent(key, k -> new ArrayList<>()).add(tower);
                else {
                    var list = towers.get(key);
                    if (list != null && list.remove(tower) && list.isEmpty()) towers.remove(key);
                }
            }
        }
    }

    public @Nullable Tower towerShell(BlockPos pos) {
        var list = towers.get(ChunkPos.asLong(pos));
        if (list != null) for (Tower owner : list) if (owner.covers(pos)) return owner;
        return null;
    }

    public @Nullable Tower towerAt(BlockPos pos) {
        var list = towers.get(ChunkPos.asLong(pos));
        if (list != null) for (Tower tower : list) if (tower.owns(pos)) return tower;
        return null;
    }

    private final Long2ObjectOpenHashMap<List<Cell>> cells = new Long2ObjectOpenHashMap<>();

    public void watchCell(Cell cell, BlockPos min, BlockPos max, boolean add) {
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                long key = ChunkPos.asLong(x, z);
                if (add) cells.computeIfAbsent(key, k -> new ArrayList<>()).add(cell);
                else {
                    var list = cells.get(key);
                    if (list != null && list.remove(cell) && list.isEmpty()) cells.remove(key);
                }
            }
        }
    }

    public @Nullable Cell cellShell(BlockPos pos) {
        var list = cells.get(ChunkPos.asLong(pos));
        if (list != null) for (Cell owner : list) if (owner.covers(pos)) return owner;
        return null;
    }

    public @Nullable Cell cellAt(BlockPos pos) {
        var list = cells.get(ChunkPos.asLong(pos));
        if (list != null) for (Cell cell : list) if (cell.owns(pos)) return cell;
        return null;
    }

    private final Long2ObjectOpenHashMap<List<Rotor>> rotors = new Long2ObjectOpenHashMap<>();

    public void watchRotor(Rotor rotor, BlockPos min, BlockPos max, boolean add) {
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                long key = ChunkPos.asLong(x, z);
                if (add) rotors.computeIfAbsent(key, k -> new ArrayList<>()).add(rotor);
                else {
                    var list = rotors.get(key);
                    if (list != null && list.remove(rotor) && list.isEmpty()) rotors.remove(key);
                }
            }
        }
    }

    public @Nullable Rotor rotorShell(BlockPos pos) {
        var list = rotors.get(ChunkPos.asLong(pos));
        if (list != null) for (Rotor owner : list) if (owner.covers(pos)) return owner;
        return null;
    }

    public @Nullable Rotor rotorAt(BlockPos pos) {
        var list = rotors.get(ChunkPos.asLong(pos));
        if (list != null) for (Rotor rotor : list) if (rotor.owns(pos)) return rotor;
        return null;
    }

    record Watch(ArmoryMultiblockTile controller, BlockPos min, BlockPos max, @Nullable BlockPos lunarBase,
                 @Nullable BlockPos coronaCenter) {
        boolean contains(BlockPos pos) {
            if (pos.getX() <= min.getX() || pos.getX() >= max.getX()
                  || pos.getY() <= min.getY() || pos.getY() >= max.getY()
                  || pos.getZ() <= min.getZ() || pos.getZ() >= max.getZ()) return false;
            if (coronaCenter != null) {
                int x = pos.getX() - coronaCenter.getX(), y = pos.getY() - coronaCenter.getY(), z = pos.getZ() - coronaCenter.getZ();
                return max.getX() - min.getX() == MegastructureKind.CORONA.sizeX - 1
                      ? CoronaGenerator.inField(x, y, z) : CoronaGenerator.inField(z, y, x);
            }
            return lunarBase == null || LunarArray.inClearance(pos.getX() - lunarBase.getX(),
                  pos.getY() - lunarBase.getY(), pos.getZ() - lunarBase.getZ());
        }
    }

    void register(Watch watch, boolean add) {
        for (int x = watch.min.getX() >> 4; x <= watch.max.getX() >> 4; x++) {
            for (int z = watch.min.getZ() >> 4; z <= watch.max.getZ() >> 4; z++) {
                long key = ChunkPos.asLong(x, z);
                if (add) {
                    chunks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(watch);
                } else {
                    var list = chunks.get(key);
                    list.remove(watch);
                    if (list.isEmpty()) chunks.remove(key);
                }
            }
        }
    }

    public void recheck(BlockPos pos) { assembly.request(pos); }

    final ProcessingCasing.Assembly assembly = new ProcessingCasing.Assembly();

    public void changed(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        if (isClear(before) && isClear(after)) return;
        if (!before.is(after.getBlock()) || after.hasProperty(BlockStateProperties.HORIZONTAL_AXIS) && before != after) {
            assembly.changed(pos, after);
        }
        if (!rotors.isEmpty() && before != after) {
            var list = rotors.get(ChunkPos.asLong(pos));
            if (list != null) for (Rotor rotor : list) rotor.changed(pos, before, after);
        }
        if (!cells.isEmpty() && before != after) {
            var list = cells.get(ChunkPos.asLong(pos));
            if (list != null) for (Cell cell : list) cell.changed(pos, before, after);
        }
        if (!towers.isEmpty() && !before.is(after.getBlock())) {
            var list = towers.get(ChunkPos.asLong(pos));
            if (list != null) for (Tower tower : list) tower.changed(pos);
        }
        if (after.getBlock() instanceof BlockReactorGlass && !before.is(after.getBlock())) {
            CoronaGenerator.windowPlaced(level, pos);
        }
        if (chunks.isEmpty()) return;
        var local = chunks.get(ChunkPos.asLong(pos));
        if (local == null) return;
        boolean clearanceChanged = isClear(before) != isClear(after);
        if (!clearanceChanged && !internalChanged(before, after)) return;
        for (var watch : local) {
            if ((watch.lunarBase != null || watch.coronaCenter != null) && !clearanceChanged || !watch.contains(pos)) continue;
            var controller = watch.controller;
            var structure = controller.getStructure();
            if (!controller.isRemoved() && structure.isValid() && structure.getController() == controller) {
                // Drop production immediately, retain the shell graph for Mekanism's next-tick check.
                structure.markForUpdate(level, false);
            }
        }
    }

    private static boolean internalChanged(BlockState before, BlockState after) {
        if (!after.is(before.getBlock())) {
            return before.getBlock() instanceof ArmoryStructureBlock old && old.part.role.internal
                  || after.getBlock() instanceof ArmoryStructureBlock next && next.part.role.internal;
        }
        return after.getBlock() instanceof ArmoryStructureBlock block && block.part.role.internal
              && block.part.role != StructurePart.CORE && block.part.role != StructurePart.FOCUS_COIL
              && before.getValue(BlockStateProperties.FACING) != after.getValue(BlockStateProperties.FACING);
    }
}
