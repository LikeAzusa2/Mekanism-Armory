package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.ConnectedTextureMask;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;

import static dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis.*;

final class CellModel extends BakedModelWrapper<BakedModel> {
    private static final net.neoforged.neoforge.client.model.data.ModelProperty<Integer> VERTICAL =
          new net.neoforged.neoforge.client.model.data.ModelProperty<>();
    private final int group;
    private final List<BakedQuad>[][] faces;

    static void install(ModelEvent.ModifyBakingResult event) {
        for (var part : List.of(CASING, CONTROLLER, PORT, GLASS, RADIANT, RESONANT,
              PhaseRotary.CASING, PhaseRotary.CONTROLLER, PhaseRotary.PORT, PhaseRotary.GLASS,
              PhaseRotary.RADIANT, PhaseRotary.RESONANT)) {
            for (var state : part.get().getStateDefinition().getPossibleStates()) {
                var key = BlockModelShaper.stateToModelLocation(state);
                var base = event.getModels().get(key);
                if (base != null) event.getModels().put(key, new CellModel(base, group(state), event));
            }
        }
    }

    private static int group(BlockState state) {
        if (state.is(PhaseRotary.GLASS.get())) return 4;
        if (state.is(PhaseRotary.RADIANT.get())) return 5;
        if (state.is(PhaseRotary.RESONANT.get())) return 6;
        if (state.is(PhaseRotary.CASING.get()) || state.is(PhaseRotary.PORT.get()) || state.is(PhaseRotary.CONTROLLER.get())) return 7;
        if (state.is(RADIANT.get()) || state.is(RESONANT.get())) return 1;
        if (state.is(GLASS.get())) return 2;
        return state.is(CONTROLLER.get()) || state.is(PORT.get()) || state.is(CASING.get()) ? 3 : 0;
    }

    @SuppressWarnings("unchecked")
    private CellModel(BakedModel base, int group, ModelEvent.ModifyBakingResult event) {
        super(base);
        this.group = group;
        faces = (List<BakedQuad>[][]) new List<?>[7][ConnectedTextureMask.STATES.length];
        var random = RandomSource.create(0);
        for (int index = 0; index < 7; index++) {
            Direction side = index == 6 ? null : Direction.values()[index];
            var quads = base.getQuads(null, side, random, ModelData.EMPTY, null);
            for (int tile = 0; tile < (group == 1 ? 4 : ConnectedTextureMask.STATES.length); tile++) {
                int variant = tile;
                faces[index][tile] = quads.stream().map(quad -> {
                    var texture = quad.getSprite().contents().name();
                    if (group == 1 && quad.getDirection().getAxis().isVertical()) return quad;
                    var sprite = event.getTextureGetter().apply(new Material(TextureAtlas.LOCATION_BLOCKS, texture.withSuffix("_ctm")));
                    if (group == 1) return ArmoryConnectedModel.remap(quad, sprite, variant, 2);
                    int mapped = ArmoryConnectedModel.connectedTile(quad, side, ConnectedTextureMask.STATES[variant]);
                    return ArmoryConnectedModel.remap(quad, sprite, mapped, 8);
                }).toList();
            }
        }
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        if (group == 1) {
            var up = world.getBlockState(pos.above());
            var down = world.getBlockState(pos.below());
            int mask = group(up) == 1 && up.getValue(AXIS) == state.getValue(AXIS) ? 1 : 0;
            if (group(down) == 1 && down.getValue(AXIS) == state.getValue(AXIS)) mask |= 2;
            return incoming.derive().with(VERTICAL, mask).build();
        }
        return incoming.derive().with(ArmoryConnectedModel.CONNECTIONS,
              group == 2 || group == 4 ? ArmoryConnectedModel.glassMasks(world, pos, state)
                    : ArmoryConnectedModel.masks(world, pos, next -> group(next) == group)).build();
    }

    @Override public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random, ModelData data, RenderType type) {
        if (group == 1) {
            Integer mask = data.get(VERTICAL);
            return faces[side == null ? 6 : side.ordinal()][mask == null ? 0 : mask];
        }
        int[] masks = data.get(ArmoryConnectedModel.CONNECTIONS);
        if (masks == null) return originalModel.getQuads(state, side, random, data, type);
        return faces[side == null ? 6 : side.ordinal()][ConnectedTextureMask.tile(masks[(side == null ? Direction.UP : side).ordinal()])];
    }
}
