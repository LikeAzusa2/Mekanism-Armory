package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.*;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.Nullable;

/** Connects shell faces while preserving native controller face layout and family-specific ports. */
public final class ArmoryConnectedModel extends BakedModelWrapper<BakedModel> {
    public static final ModelProperty<int[]> CONNECTIONS = new ModelProperty<>();
    public static final ModelProperty<Integer> PORT_MODE = new ModelProperty<>();
    public static final int SHELL_TINT = 1901;
    public static final int PORT_TINT = 1902;
    private final ArmoryStructureBlock block;
    private final List<BakedQuad>[][] faces;
    private final List<BakedQuad>[] details;

    @SuppressWarnings("unchecked")
    public ArmoryConnectedModel(BakedModel base, TextureAtlasSprite atlas, TextureAtlasSprite casing, TextureAtlasSprite ports, BlockState state) {
        super(base);
        this.block = (ArmoryStructureBlock) state.getBlock();
        Direction display = block.part.role == StructurePart.CONTROLLER ? state.getValue(BlockStateProperties.FACING) : null;
        faces = (List<BakedQuad>[][]) new List<?>[6][ConnectedTextureMask.STATES.length];
        details = (List<BakedQuad>[]) new List<?>[ArmoryPortMode.values().length];
        RandomSource random = RandomSource.create(0);
        for (Direction side : Direction.values()) {
            List<BakedQuad> source = base.getQuads(null, side, random, ModelData.EMPTY, null);
            TextureAtlasSprite surface = block.part.role == StructurePart.CONTROLLER && side != display ? casing : atlas;
            for (int tile = 0; tile < ConnectedTextureMask.STATES.length; tile++) {
                List<BakedQuad> result = new ArrayList<>(source.size());
                for (BakedQuad quad : source) {
                    result.add(quad.getTintIndex() == SHELL_TINT
                          ? remap(quad, surface, connectedTile(quad, side, ConnectedTextureMask.STATES[tile])) : quad);
                }
                faces[side.ordinal()][tile] = List.copyOf(result);
            }
        }
        List<BakedQuad> source = base.getQuads(null, null, random, ModelData.EMPTY, null);
        for (int mode = 0; mode < details.length; mode++) {
            List<BakedQuad> result = new ArrayList<>(source.size());
            for (BakedQuad quad : source) result.add(quad.getTintIndex() == PORT_TINT ? remap(quad, ports, block.part.family.kind.ordinal() * 8 + mode) : quad);
            details[mode] = List.copyOf(result);
        }
    }

    private static Direction faceUp(Direction face) {
        return face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
    }

    private static Direction faceRight(Direction face) {
        return switch (face) {
            case NORTH -> Direction.WEST; case SOUTH, UP, DOWN -> Direction.EAST;
            case EAST -> Direction.NORTH; case WEST -> Direction.SOUTH;
        };
    }

    /** Map world neighbours into the actual baked UV axes, including rotated housing faces. */
    private static int connectedTile(BakedQuad quad, Direction face, int mask) {
        int[] vertices = quad.getVertices();
        int stride = vertices.length / 4;
        Direction textureUp = null, textureRight = null;
        for (int vertex = 1; vertex < 4; vertex++) {
            int offset = vertex * stride;
            float du = Float.intBitsToFloat(vertices[offset + 4]) - Float.intBitsToFloat(vertices[4]);
            float dv = Float.intBitsToFloat(vertices[offset + 5]) - Float.intBitsToFloat(vertices[5]);
            float dx = Float.intBitsToFloat(vertices[offset]) - Float.intBitsToFloat(vertices[0]);
            float dy = Float.intBitsToFloat(vertices[offset + 1]) - Float.intBitsToFloat(vertices[1]);
            float dz = Float.intBitsToFloat(vertices[offset + 2]) - Float.intBitsToFloat(vertices[2]);
            if (du != 0 && dv == 0) textureRight = Direction.getNearest(dx * du, dy * du, dz * du);
            if (dv != 0 && du == 0) textureUp = Direction.getNearest(-dx * dv, -dy * dv, -dz * dv);
        }
        if (textureUp == null || textureRight == null) throw new IllegalArgumentException("Connected skin requires rectangular UVs");
        Direction up = faceUp(face), right = faceRight(face);
        Direction[] worldEdges = {up, right, up.getOpposite(), right.getOpposite()};
        Direction[] textureEdges = {textureUp, textureRight, textureUp.getOpposite(), textureRight.getOpposite()};
        int transformed = 0;
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            if (textureEdges[i] == worldEdges[j] && (mask & (1 << j)) != 0) transformed |= 1 << i;
            Direction a = textureEdges[i], b = textureEdges[(i + 1) % 4];
            Direction c = worldEdges[j], d = worldEdges[(j + 1) % 4];
            if ((a == c && b == d || a == d && b == c) && (mask & (16 << j)) != 0) transformed |= 16 << i;
        }
        return ConnectedTextureMask.tile(transformed);
    }

    private static BakedQuad remap(BakedQuad quad, TextureAtlasSprite target, int tile) {
        int[] vertices = quad.getVertices().clone();
        int stride = vertices.length / 4;
        TextureAtlasSprite source = quad.getSprite();
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * stride;
            float u = source.getUOffset(Float.intBitsToFloat(vertices[offset + 4]));
            float v = source.getVOffset(Float.intBitsToFloat(vertices[offset + 5]));
            vertices[offset + 4] = Float.floatToRawIntBits(target.getU(((tile % 8) + u) / 8F));
            vertices[offset + 5] = Float.floatToRawIntBits(target.getV(((tile / 8) + v) / 8F));
        }
        return new BakedQuad(vertices, -1, quad.getDirection(), target, quad.isShade(), quad.hasAmbientOcclusion());
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        int[] masks = new int[6];
        for (Direction face : Direction.values()) {
            Direction up = faceUp(face), right = faceRight(face);
            Direction[] edges = {up, right, up.getOpposite(), right.getOpposite()};
            int mask = 0;
            for (int i = 0; i < 4; i++) {
                if (connects(world.getBlockState(pos.relative(edges[i])))) mask |= 1 << i;
                if (connects(world.getBlockState(pos.relative(edges[i]).relative(edges[(i + 1) % 4])))) mask |= 16 << i;
            }
            masks[face.ordinal()] = mask;
        }
        int mode = world.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile && tile.isPort() ? tile.portMode : 0;
        return incoming.derive().with(CONNECTIONS, masks).with(PORT_MODE, mode).build();
    }

    private boolean connects(BlockState state) {
        if (!(state.getBlock() instanceof ArmoryStructureBlock other) || other.part.family != block.part.family || other.part.role.internal) return false;
        return block.part.role == StructurePart.GLASS ? other.part.role == StructurePart.GLASS : other.part.role != StructurePart.GLASS;
    }

    @Override public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType renderType) {
        int[] masks = data.get(CONNECTIONS);
        if (masks == null) return originalModel.getQuads(state, side, random, data, renderType);
        if (side != null) return faces[side.ordinal()][ConnectedTextureMask.tile(masks[side.ordinal()])];
        Integer mode = data.get(PORT_MODE);
        return details[mode == null ? 0 : mode];
    }
}
