package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.horizon.HorizonBlocks;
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

/** Ordinary architecture, no structure membership or per-block tickers. */
final class OutpostModel extends BakedModelWrapper<BakedModel> {
    private final List<BakedQuad>[][] faces;

    static void install(ModelEvent.ModifyBakingResult event) {
        for (var part : List.of(HorizonBlocks.HULL, HorizonBlocks.FRAME, HorizonBlocks.GLASS)) {
            var key = BlockModelShaper.stateToModelLocation(part.get().defaultBlockState());
            var base = event.getModels().get(key);
            if (base != null) event.getModels().put(key, new OutpostModel(base, event));
        }
    }

    @SuppressWarnings("unchecked")
    private OutpostModel(BakedModel base, ModelEvent.ModifyBakingResult event) {
        super(base);
        faces = (List<BakedQuad>[][]) new List<?>[6][ConnectedTextureMask.STATES.length];
        var random = RandomSource.create(0);
        for (var side : Direction.values()) {
            var quads = base.getQuads(null, side, random, ModelData.EMPTY, null);
            for (int tile = 0; tile < ConnectedTextureMask.STATES.length; tile++) {
                int mask = ConnectedTextureMask.STATES[tile];
                faces[side.ordinal()][tile] = quads.stream().map(quad -> {
                    var texture = quad.getSprite().contents().name();
                    var sprite = event.getTextureGetter().apply(new Material(TextureAtlas.LOCATION_BLOCKS, texture.withSuffix("_ctm")));
                    int mapped = ArmoryConnectedModel.connectedTile(quad, side, mask);
                    return ArmoryConnectedModel.remap(quad, sprite, mapped, 8);
                }).toList();
            }
        }
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        return incoming.derive().with(ArmoryConnectedModel.CONNECTIONS, state.is(HorizonBlocks.GLASS.get())
              ? ArmoryConnectedModel.glassMasks(world, pos, state)
              : ArmoryConnectedModel.masks(world, pos, next -> next.is(state.getBlock()))).build();
    }

    @Override public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random, ModelData data, RenderType type) {
        int[] masks = data.get(ArmoryConnectedModel.CONNECTIONS);
        if (masks == null || side == null) return originalModel.getQuads(state, side, random, data, type);
        return faces[side.ordinal()][ConnectedTextureMask.tile(masks[side.ordinal()])];
    }
}
