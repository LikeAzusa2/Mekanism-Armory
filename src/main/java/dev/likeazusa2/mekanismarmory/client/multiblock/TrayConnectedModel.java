package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.ConnectedTextureMask;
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

import static dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation.*;

final class TrayConnectedModel extends BakedModelWrapper<BakedModel> {
    private final int group;
    private final List<BakedQuad>[][] faces;

    static void install(ModelEvent.ModifyBakingResult event) {
        for (var part : List.of(CASING, CONTROLLER, PORT, TOP, RADIANT, RESONANT)) {
            for (var state : part.get().getStateDefinition().getPossibleStates()) {
                var key = BlockModelShaper.stateToModelLocation(state);
                var base = event.getModels().get(key);
                if (base != null) event.getModels().put(key, new TrayConnectedModel(base, group(state), event));
            }
        }
    }

    private static int group(BlockState state) {
        if (state.is(RADIANT.get()) || state.is(RESONANT.get())) return 1;
        if (state.is(TOP.get())) return 2;
        return state.is(CONTROLLER.get()) || state.is(PORT.get()) || state.is(CASING.get()) ? 3 : 0;
    }

    @SuppressWarnings("unchecked")
    private TrayConnectedModel(BakedModel base, int group, ModelEvent.ModifyBakingResult event) {
        super(base);
        this.group = group;
        faces = (List<BakedQuad>[][]) new List<?>[7][ConnectedTextureMask.STATES.length];
        var random = RandomSource.create(0);
        for (int index = 0; index < 7; index++) {
            Direction side = index == 6 ? null : Direction.values()[index];
            var quads = base.getQuads(null, side, random, ModelData.EMPTY, null);
            for (int tile = 0; tile < ConnectedTextureMask.STATES.length; tile++) {
                int mask = ConnectedTextureMask.STATES[tile];
                faces[index][tile] = quads.stream().map(quad -> {
                    var texture = quad.getSprite().contents().name();
                    var sprite = event.getTextureGetter().apply(new Material(TextureAtlas.LOCATION_BLOCKS, texture.withSuffix("_ctm")));
                    boolean edge = group == 1 && side != null;
                    // Both unculled surfaces share the top face's world axes. Use those
                    // axes when transforming each quad into its own UV orientation.
                    int mapped = ArmoryConnectedModel.connectedTile(quad, side == null ? Direction.UP : side, mask);
                    if (edge) {
                        int bits = ConnectedTextureMask.STATES[mapped];
                        mapped = ((bits & 2) >> 1) | ((bits & 8) >> 2);
                    }
                    return ArmoryConnectedModel.remap(quad, sprite, mapped, edge ? 2 : 8);
                }).toList();
            }
        }
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        return incoming.derive().with(ArmoryConnectedModel.CONNECTIONS,
              ArmoryConnectedModel.masks(world, pos, next -> group(next) == group)).build();
    }

    @Override public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random, ModelData data, RenderType type) {
        int[] masks = data.get(ArmoryConnectedModel.CONNECTIONS);
        if (masks == null) return originalModel.getQuads(state, side, random, data, type);
        // Unculled tray top and underside share the same four horizontal neighbors.
        return faces[side == null ? 6 : side.ordinal()][ConnectedTextureMask.tile(masks[(side == null ? Direction.UP : side).ordinal()])];
    }
}
