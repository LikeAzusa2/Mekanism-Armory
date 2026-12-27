package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.Nullable;

/** Fallback for Mekanism's vanilla cube when no connected-texture loader has handled it. */
final class CoronaWindowModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Integer> LINKS = new ModelProperty<>();
    private static final Direction[] SIDES = Direction.values();
    private static final ChunkRenderTypeSet CLEAR = ChunkRenderTypeSet.of(RenderType.cutout());
    private final Block ring = ArmoryMegastructures.family(MegastructureKind.CORONA).get(StructurePart.INDUCTION_RING).block.get();
    private final List<BakedQuad>[][] faces;

    static void install(Map<ModelResourceLocation, BakedModel> models) {
        var state = GeneratorsBlocks.REACTOR_GLASS.get().defaultBlockState();
        var key = BlockModelShaper.stateToModelLocation(state);
        if (!(models.get(key) instanceof SimpleBakedModel model)) return;
        var random = RandomSource.create(0);
        for (var side : SIDES) {
            var quads = model.getQuads(state, side, random, ModelData.EMPTY, null);
            if (quads.size() != 1 || !quads.getFirst().getSprite().contents().name().getPath().equals("block/reactor_glass")) return;
        }
        models.put(key, new CoronaWindowModel(model, state));
    }

    @SuppressWarnings("unchecked")
    private CoronaWindowModel(BakedModel base, BlockState state) {
        super(base);
        faces = (List<BakedQuad>[][]) new List<?>[SIDES.length][64];
        var random = RandomSource.create(0);
        for (var side : SIDES) {
            var quad = base.getQuads(state, side, random, ModelData.EMPTY, null).getFirst();
            var up = ArmoryConnectedModel.faceUp(side);
            var right = ArmoryConnectedModel.faceRight(side);
            var edges = new Direction[]{up, right, up.getOpposite(), right.getOpposite()};
            BakedQuad[] rim = new BakedQuad[4];
            if (CoronaField.LATE_COMPOSITE) {
                for (int i = 0; i < 4; i++) rim[i] = edge(quad, edges[i]);
            }
            for (int mask = 0; mask < 16; mask++) {
                int links = 0;
                for (int i = 0; i < 4; i++) if ((mask & 1 << i) != 0) links |= 1 << edges[i].ordinal();
                List<BakedQuad> variant;
                if (CoronaField.LATE_COMPOSITE) {
                    var border = new ArrayList<BakedQuad>(4);
                    for (int i = 0; i < 4; i++) if ((mask & 1 << i) == 0) border.add(rim[i]);
                    variant = List.copyOf(border);
                } else {
                    variant = List.of(mask == 0 ? quad : connect(quad, mask));
                }
                for (int normal = 0; normal < 4; normal++) {
                    int index = links | (normal & 1) << side.ordinal() | (normal >> 1) << side.getOpposite().ordinal();
                    faces[side.ordinal()][index] = variant;
                }
            }
        }
    }

    // Shader packs use different alpha thresholds. Only emit the outer one-pixel strips
    // so the low-alpha centre cannot become a solid wall or hide the post-composited star.
    private static BakedQuad edge(BakedQuad quad, Direction edge) {
        var sprite = quad.getSprite();
        int[] vertices = quad.getVertices().clone();
        int axis = edge.getAxis().ordinal();
        boolean positive = edge.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        boolean vertical = edge.getAxis() == Direction.Axis.Y || quad.getDirection().getAxis() == Direction.Axis.Y
              && edge.getAxis() == Direction.Axis.Z;
        for (int i = 0; i < vertices.length; i += vertices.length / 4) {
            if ((Float.intBitsToFloat(vertices[i + axis]) > .5F) == positive) continue;
            vertices[i + axis] = Float.floatToRawIntBits(positive ? .9375F : .0625F);
            int coord = i + (vertical ? 5 : 4);
            float value = Float.intBitsToFloat(vertices[coord]);
            float offset = (vertical ? sprite.getVOffset(value) : sprite.getUOffset(value)) < .5F ? .94F : .06F;
            vertices[coord] = Float.floatToRawIntBits(vertical ? sprite.getV(offset) : sprite.getU(offset));
        }
        return new BakedQuad(vertices, quad.getTintIndex(), quad.getDirection(), sprite, quad.isShade(), quad.hasAmbientOcclusion());
    }

    // Skip the native one-pixel rim on shared edges. Preserve the original tint, glass and single quad.
    private static BakedQuad connect(BakedQuad quad, int mask) {
        var sprite = quad.getSprite();
        int[] vertices = quad.getVertices().clone();
        for (int i = 0; i < vertices.length; i += vertices.length / 4) {
            float u = sprite.getUOffset(Float.intBitsToFloat(vertices[i + 4]));
            float v = sprite.getVOffset(Float.intBitsToFloat(vertices[i + 5]));
            if ((mask & (u < .5F ? 8 : 2)) != 0) vertices[i + 4] = Float.floatToRawIntBits(sprite.getU(u < .5F ? .066F : .934F));
            if ((mask & (v < .5F ? 1 : 4)) != 0) vertices[i + 5] = Float.floatToRawIntBits(sprite.getV(v < .5F ? .066F : .934F));
        }
        return new BakedQuad(vertices, quad.getTintIndex(), quad.getDirection(), sprite, quad.isShade(), quad.hasAmbientOcclusion());
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        // Every five-block row terminates at an induction ring at most three steps away.
        var at = new BlockPos.MutableBlockPos();
        int links = 0;
        boolean window = false;
        for (var side : SIDES) {
            var next = world.getBlockState(at.setWithOffset(pos, side));
            if (next.is(state.getBlock())) links |= 1 << side.ordinal();
            if (!window && side.getAxis().isHorizontal()) {
                for (int i = 1; i < 3 && next.is(state.getBlock()); i++) next = world.getBlockState(at.move(side));
                window = next.is(ring) || next.is(dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation.CASING.get());
            }
        }
        return window && links != 0 ? incoming.derive().with(LINKS, links).build() : incoming;
    }

    @Override public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        // Iris composites the star after terrain. Let only the dark rim write depth in this pass.
        if (CoronaField.LATE_COMPOSITE && data.has(LINKS)) return CLEAR;
        return originalModel.getRenderTypes(state, random, data);
    }

    @Override public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random,
          ModelData data, @Nullable RenderType renderType) {
        Integer links = data.get(LINKS);
        if (links == null || side == null) return originalModel.getQuads(state, side, random, data, renderType);
        return faces[side.ordinal()][links];
    }
}
