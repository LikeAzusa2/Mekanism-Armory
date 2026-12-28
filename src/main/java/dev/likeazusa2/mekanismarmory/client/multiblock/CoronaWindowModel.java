package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.ConnectedTextureMask;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation;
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
    private static final ModelProperty<int[]> LINKS = new ModelProperty<>();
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
        faces = (List<BakedQuad>[][]) new List<?>[SIDES.length][ConnectedTextureMask.STATES.length];
        var random = RandomSource.create(0);
        for (var side : SIDES) {
            var quad = base.getQuads(state, side, random, ModelData.EMPTY, null).getFirst();
            for (int i = 0; i < ConnectedTextureMask.STATES.length; i++) {
                int tile = ArmoryConnectedModel.connectedTile(quad, side, ConnectedTextureMask.STATES[i]);
                faces[side.ordinal()][i] = window(quad, ConnectedTextureMask.STATES[tile]);
            }
        }
    }

    // A missing diagonal needs exactly one opaque texel where the two neighbouring rims meet.
    // Partition the face at bake time so no two translucent quads cover the same pixel.
    private static List<BakedQuad> window(BakedQuad quad, int mask) {
        int corners = 0;
        for (int i = 0; i < 4; i++) {
            int pair = 1 << i | 1 << ((i + 1) & 3);
            if ((mask & pair) == pair && (mask & (16 << i)) == 0) corners |= 1 << i;
        }
        boolean clear = CoronaField.LATE_COMPOSITE;
        if (!clear && corners == 0) return List.of(mask == 0 ? quad : connect(quad, mask));

        // Shader packs use different alpha thresholds. Only the dark rim may write depth
        // in front of the post-composited star. Keep the native glass in the ordinary pass.
        var result = new ArrayList<BakedQuad>(7);
        int left = (mask & 8) == 0 ? 1 : 0, right = (mask & 2) == 0 ? 15 : 16;
        int top = (mask & 1) == 0 ? 1 : 0, bottom = (mask & 4) == 0 ? 15 : 16;
        if (top != 0) result.add(region(quad, 0, 0, 16, 1, false));
        if (bottom != 16) result.add(region(quad, 0, 15, 16, 16, false));
        if (left != 0) result.add(region(quad, 0, top, 1, bottom, false));
        if (right != 16) result.add(region(quad, 15, top, 16, bottom, false));
        if ((corners & 9) != 0) {
            row(result, quad, left, right, 0, (corners & 8) != 0, (corners & 1) != 0, clear);
            top++;
        }
        if ((corners & 6) != 0) {
            row(result, quad, left, right, 15, (corners & 4) != 0, (corners & 2) != 0, clear);
            bottom--;
        }
        if (!clear) result.add(region(quad, left, top, right, bottom, true));
        return List.copyOf(result);
    }

    private static void row(List<BakedQuad> result, BakedQuad quad, int left, int right, int y,
          boolean start, boolean end, boolean clear) {
        if (start) result.add(region(quad, 0, y, 1, y + 1, false));
        if (end) result.add(region(quad, 15, y, 16, y + 1, false));
        if (!clear) result.add(region(quad, start ? 1 : left, y, end ? 15 : right, y + 1, true));
    }

    // Coordinates are in the native 16x16 sprite. Interpolate the baked positions in UV
    // space so the little corner squares also land on the right side of top/bottom faces.
    private static BakedQuad region(BakedQuad quad, int x0, int y0, int x1, int y1, boolean glass) {
        var sprite = quad.getSprite();
        int[] source = quad.getVertices();
        int[] vertices = source.clone();
        int stride = source.length / 4;
        for (int i = 0; i < source.length; i += stride) {
            boolean left = sprite.getUOffset(Float.intBitsToFloat(source[i + 4])) < .5F;
            boolean top = sprite.getVOffset(Float.intBitsToFloat(source[i + 5])) < .5F;
            int x = left ? x0 : x1, y = top ? y0 : y1;
            int a = (i + stride) % source.length, b = (i + 3 * stride) % source.length;
            boolean across = source[a + 4] != source[i + 4];
            float u = (left ? x : 16 - x) / 16F, v = (top ? y : 16 - y) / 16F;
            for (int axis = 0; axis < 3; axis++) {
                float origin = Float.intBitsToFloat(source[i + axis]);
                float dx = Float.intBitsToFloat(source[(across ? a : b) + axis]) - origin;
                float dy = Float.intBitsToFloat(source[(across ? b : a) + axis]) - origin;
                vertices[i + axis] = Float.floatToRawIntBits(origin + dx * u + dy * v);
            }
            float tx = glass ? 1 + x * .875F : x, ty = glass ? 1 + y * .875F : y;
            vertices[i + 4] = Float.floatToRawIntBits(sprite.getU((tx + (left ? .02F : -.02F)) / 16));
            vertices[i + 5] = Float.floatToRawIntBits(sprite.getV((ty + (top ? .02F : -.02F)) / 16));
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
            if ((mask & 10) != 0) vertices[i + 4] = Float.floatToRawIntBits(sprite.getU(endpoint(u, mask, 8, 2)));
            if ((mask & 5) != 0) vertices[i + 5] = Float.floatToRawIntBits(sprite.getV(endpoint(v, mask, 1, 4)));
        }
        return new BakedQuad(vertices, quad.getTintIndex(), quad.getDirection(), sprite, quad.isShade(), quad.hasAmbientOcclusion());
    }

    private static float endpoint(float uv, int mask, int start, int end) {
        // If only one rim is cropped, compensate at the other end so its width
        // stays exactly 1/16 of a block, matching the baked corner squares.
        boolean low = uv < .5F;
        float inset = (mask & (low ? start : end)) != 0 ? .066F : .066F / 15;
        return low ? inset : 1 - inset;
    }

    // Across the corona window the glass takes a one-block step between two
    // parallel sheets. The short joining face is seen through the other sheet.
    // Keep the side rails on both sheets, but no transverse seam or floating cap.
    private static void joinStep(BlockAndTintGetter world, BlockPos pos, Block glass, Direction row,
          BlockPos.MutableBlockPos at, int[] masks) {
        int profile = masks[row.ordinal()];
        if (profile != 3 && profile != 6 && profile != 9 && profile != 12) return;
        Direction vertical = (profile & 1) != 0 ? Direction.UP : Direction.DOWN;
        Direction right = ArmoryConnectedModel.faceRight(row);
        Direction horizontal = (profile & 2) != 0 ? right : right.getOpposite();
        if (world.getBlockState(at.setWithOffset(pos, horizontal).move(vertical.getOpposite())).is(glass)) {
            bend(masks, horizontal.getOpposite(), vertical.getOpposite());
        } else if (world.getBlockState(at.setWithOffset(pos, vertical).move(horizontal.getOpposite())).is(glass)) {
            bend(masks, vertical.getOpposite(), horizontal.getOpposite());
        }
    }

    private static void bend(int[] masks, Direction face, Direction step) {
        masks[step.ordinal()] = 0xFF;
        Direction up = ArmoryConnectedModel.faceUp(face), right = ArmoryConnectedModel.faceRight(face);
        int edge = step == up ? 0 : step == right ? 1 : step == up.getOpposite() ? 2 : 3;
        masks[face.ordinal()] |= (1 << edge) | (16 << edge) | (16 << ((edge + 3) & 3));
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        // A five-wide window is never more than three cells from its frame. A hole in the
        // row must not turn just one of the adjacent panes back into an isolated cube.
        var at = new BlockPos.MutableBlockPos();
        for (var side : Direction.Plane.HORIZONTAL) {
            at.set(pos);
            for (int distance = 1; distance <= 3; distance++) {
                var next = world.getBlockState(at.move(side));
                if (next.is(ring) || next.is(Distillation.CASING.get())) {
                    var masks = ArmoryConnectedModel.glassMasks(world, pos, state);
                    if (next.is(ring)) joinStep(world, pos, state.getBlock(), side, at, masks);
                    for (int mask : masks) if (mask != 0) return incoming.derive().with(LINKS, masks).build();
                    return incoming;
                }
                if (!next.is(state.getBlock()) && !next.isAir()) break;
            }
        }
        return incoming;
    }

    @Override public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        // Iris composites the star after terrain. Let only the dark rim write depth in this pass.
        if (CoronaField.LATE_COMPOSITE && data.has(LINKS)) return CLEAR;
        return originalModel.getRenderTypes(state, random, data);
    }

    @Override public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random,
          ModelData data, @Nullable RenderType renderType) {
        int[] links = data.get(LINKS);
        if (links == null || side == null) return originalModel.getQuads(state, side, random, data, renderType);
        return faces[side.ordinal()][ConnectedTextureMask.tile(links[side.ordinal()])];
    }
}
