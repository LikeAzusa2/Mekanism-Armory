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
    private static final ModelProperty<Integer> CORONA_ROUTE = new ModelProperty<>();
    private static final ModelProperty<Boolean> LUNAR = new ModelProperty<>();
    public static final int SHELL_TINT = 1901;
    public static final int PORT_TINT = 1902;
    private final ArmoryStructureBlock block;
    private final boolean packedCorona;
    private final List<BakedQuad>[][][] faces;
    private final List<BakedQuad>[] details;
    private final @Nullable Direction lunarDisplay;
    private final List<List<BakedQuad>> lunarFaces;

    @SuppressWarnings("unchecked")
    public ArmoryConnectedModel(BakedModel base, TextureAtlasSprite atlas, TextureAtlasSprite casing, TextureAtlasSprite ports,
          TextureAtlasSprite lunarIcon, BlockState state) {
        super(base);
        this.block = (ArmoryStructureBlock) state.getBlock();
        packedCorona = block.part.family.kind == MegastructureKind.CORONA
              && (block.part.role == StructurePart.PORT || CoronaTracks.routed(block.part.role));
        Direction display = block.part.role == StructurePart.CONTROLLER ? state.getValue(BlockStateProperties.FACING) : null;
        lunarDisplay = block.part.family.kind == MegastructureKind.CONDENSER ? display : null;
        lunarFaces = lunarDisplay == null ? List.of() : new ArrayList<>(ConnectedTextureMask.STATES.length);
        faces = (List<BakedQuad>[][][]) new List<?>[6][][];
        details = (List<BakedQuad>[]) new List<?>[ArmoryPortMode.values().length];
        RandomSource random = RandomSource.create(0);
        for (Direction side : Direction.values()) {
            List<BakedQuad> source = base.getQuads(null, side, random, ModelData.EMPTY, null);
            if (packedCorona) {
                // Single-sided, unrotated cubes. Frame and inset share one opaque quad even on
                // thick rings. Prebake the finite combinations once, never during chunk rebuilds.
                int count = CoronaAtlas.size(block.part.role);
                var sideFaces = (List<BakedQuad>[][]) new List<?>[1][count];
                faces[side.ordinal()] = sideFaces;
                for (int tile = 0; tile < count; tile++) {
                    var skin = new ArrayList<BakedQuad>(source.size());
                    for (BakedQuad quad : source) {
                        skin.add(quad.getTintIndex() == SHELL_TINT ? remap(quad, atlas, tile, 16) : quad);
                    }
                    sideFaces[0][tile] = List.copyOf(skin);
                }
                continue;
            }
            TextureAtlasSprite surface = block.part.role == StructurePart.CONTROLLER && side != display ? casing : atlas;
            // The shared condenser controller only swaps the screen. Reuse its connected metal frame.
            int screen = -1;
            if (side == lunarDisplay) {
                for (int i = 0; i < source.size(); i++) {
                    if (!source.get(i).isTinted()) {
                        screen = i;
                        break;
                    }
                }
            }
            BakedQuad lunarLED = screen < 0 ? null : remap(source.get(screen), lunarIcon, 0, 1);
            // A sided LED is culled with its housing. Bake its UVs once per mode, independently of CTM.
            var lights = source.stream().filter(q -> q.getTintIndex() == PORT_TINT).toList();
            int variants = lights.isEmpty() ? 1 : details.length;
            var sideFaces = (List<BakedQuad>[][]) new List<?>[variants][ConnectedTextureMask.STATES.length];
            faces[side.ordinal()] = sideFaces;
            var overlays = new ArrayList<List<BakedQuad>>(variants);
            for (int mode = 0; mode < variants; mode++) {
                int index = block.part.family.kind.ordinal() * 8 + mode;
                overlays.add(lights.stream().map(q -> remap(q, ports, index)).toList());
            }
            for (int tile = 0; tile < ConnectedTextureMask.STATES.length; tile++) {
                var skin = new ArrayList<BakedQuad>(source.size());
                for (BakedQuad quad : source) {
                    if (quad.getTintIndex() == PORT_TINT) continue;
                    skin.add(quad.getTintIndex() == SHELL_TINT
                          ? remap(quad, surface, connectedTile(quad, side, ConnectedTextureMask.STATES[tile])) : quad);
                }
                if (lights.isEmpty()) {
                    sideFaces[0][tile] = List.copyOf(skin);
                    if (lunarLED != null) {
                        skin.set(screen, lunarLED);
                        lunarFaces.add(List.copyOf(skin));
                    }
                } else {
                    for (int mode = 0; mode < variants; mode++) {
                        var lit = new ArrayList<>(skin);
                        lit.addAll(overlays.get(mode));
                        sideFaces[mode][tile] = List.copyOf(lit);
                    }
                }
            }
        }
        List<BakedQuad> source = base.getQuads(null, null, random, ModelData.EMPTY, null);
        for (int mode = 0; mode < details.length; mode++) {
            List<BakedQuad> result = new ArrayList<>(source.size());
            for (BakedQuad quad : source) result.add(quad.getTintIndex() == PORT_TINT ? remap(quad, ports, block.part.family.kind.ordinal() * 8 + mode) : quad);
            details[mode] = List.copyOf(result);
        }
    }

    static Direction faceUp(Direction face) {
        return face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
    }

    static Direction faceRight(Direction face) {
        return switch (face) {
            case NORTH -> Direction.WEST; case SOUTH, UP, DOWN -> Direction.EAST;
            case EAST -> Direction.NORTH; case WEST -> Direction.SOUTH;
        };
    }

    /** Map world neighbours into the actual baked UV axes, including rotated housing faces. */
    static int connectedTile(BakedQuad quad, Direction face, int mask) {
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
        return remap(quad, target, tile, 8);
    }

    static BakedQuad remap(BakedQuad quad, TextureAtlasSprite target, int tile, int grid) {
        int[] vertices = quad.getVertices().clone();
        int stride = vertices.length / 4;
        TextureAtlasSprite source = quad.getSprite();
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * stride;
            float u = source.getUOffset(Float.intBitsToFloat(vertices[offset + 4]));
            float v = source.getVOffset(Float.intBitsToFloat(vertices[offset + 5]));
            vertices[offset + 4] = Float.floatToRawIntBits(target.getU(((tile % grid) + u) / grid));
            vertices[offset + 5] = Float.floatToRawIntBits(target.getV(((tile / grid) + v) / grid));
        }
        return new BakedQuad(vertices, -1, quad.getDirection(), target, quad.isShade(), quad.hasAmbientOcclusion());
    }

    private static final Direction[] SIDES = Direction.values();
    private static final Direction[][] EDGES = new Direction[6][];
    static {
        for (Direction side : SIDES) {
            Direction up = faceUp(side), right = faceRight(side);
            EDGES[side.ordinal()] = new Direction[]{up, right, up.getOpposite(), right.getOpposite()};
        }
    }

    static int[] masks(BlockAndTintGetter world, BlockPos pos, java.util.function.Predicate<BlockState> predicate) {
        return masks(world, pos, predicate, false);
    }

    static int[] glassMasks(BlockAndTintGetter world, BlockPos pos, BlockState state) {
        var glass = state.getBlock();
        return masks(world, pos, other -> other.is(glass), true);
    }

    private static int[] masks(BlockAndTintGetter world, BlockPos pos, java.util.function.Predicate<BlockState> predicate, boolean glass) {
        int[] masks = new int[6];
        var at = new BlockPos.MutableBlockPos();
        int adjacent = 0;
        for (Direction side : SIDES) {
            if (predicate.test(world.getBlockState(at.setWithOffset(pos, side)))) adjacent |= 1 << side.ordinal();
        }
        for (Direction face : SIDES) {
            Direction[] edges = EDGES[face.ordinal()];
            int mask = 0;
            for (int i = 0; i < 4; i++) {
                Direction a = edges[i], b = edges[(i + 1) % 4];
                if ((adjacent & (1 << a.ordinal())) == 0) continue;
                mask |= 1 << i;
                if ((adjacent & (1 << b.ordinal())) != 0 && predicate.test(world.getBlockState(at.setWithOffset(pos, a).move(b)))) {
                    mask |= 16 << i;
                }
            }
            // A narrow return into the glass projects its back edge and end cap
            // through the adjoining pane. Only that side uses the clear centre.
            boolean narrow = mask != 0 && ((mask & 5) == 0 || (mask & 10) == 0);
            if (glass && narrow && (adjacent & (1 << face.ordinal())) == 0) {
                for (int i = 0; i < 4; i++) {
                    if ((mask & (1 << i)) != 0 && predicate.test(world.getBlockState(at.setWithOffset(pos, face).move(edges[i])))) {
                        mask = 0xFF;
                        break;
                    }
                }
            }
            masks[face.ordinal()] = mask;
        }
        return masks;
    }

    @Override public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData incoming) {
        int[] masks = block.part.role == StructurePart.GLASS ? glassMasks(world, pos, state) : masks(world, pos, this::connects);
        int mode = block.part.role == StructurePart.PORT && world.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile ? tile.portMode : 0;
        var data = incoming.derive().with(CONNECTIONS, masks).with(PORT_MODE, mode);
        if (CoronaTracks.routed(block.part.role) && world.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile) {
            data.with(CORONA_ROUTE, tile.coronaRoute());
        }
        if (lunarDisplay != null && world.getBlockEntity(pos) instanceof ArmoryMultiblockTile controller) {
            data.with(LUNAR, controller.isLunarArray());
        }
        return data.build();
    }

    private boolean connects(BlockState state) {
        if (!(state.getBlock() instanceof ArmoryStructureBlock other) || other.part.family != block.part.family || other.part.role.internal) return false;
        if (block.part.role.lunar() || other.part.role.lunar()) return block == other;
        if (CoronaTracks.routed(block.part.role) || CoronaTracks.routed(other.part.role)) return block == other;
        return block.part.role == StructurePart.GLASS ? other.part.role == StructurePart.GLASS : other.part.role != StructurePart.GLASS;
    }

    @Override public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType renderType) {
        int[] masks = data.get(CONNECTIONS);
        if (masks == null) return originalModel.getQuads(state, side, random, data, renderType);
        Integer stored = data.get(PORT_MODE);
        int mode = stored == null ? 0 : stored;
        if (side == null) return details[mode];
        int tile = ConnectedTextureMask.tile(masks[side.ordinal()]);
        if (packedCorona) {
            Integer route = data.get(CORONA_ROUTE);
            tile = CoronaAtlas.index(block.part.role, tile, mode, route == null ? 0 : route, side);
        }
        if (side == lunarDisplay && !lunarFaces.isEmpty() && Boolean.TRUE.equals(data.get(LUNAR))) return lunarFaces.get(tile);
        var variants = faces[side.ordinal()];
        return variants[variants.length == 1 ? 0 : mode][tile];
    }

    /** Layout of the 16x16-cell atlases for corona ports and directional inlays. */
    private static final class CoronaAtlas {
        private static final int COUNT = ConnectedTextureMask.STATES.length;
        private static final int[][] RING = new int[COUNT][16];
        private static final int RING_SIZE;
        static {
            // Loose CTM, then plain joined metal, then all two-way routes contained in each mask.
            int next = COUNT * 2;
            for (int tile = 0; tile < COUNT; tile++) {
                int mask = ConnectedTextureMask.STATES[tile];
                for (int path = 0; path < 16; path++) {
                    RING[tile][path] = Integer.bitCount(path) == 2 && (mask & path) == path ? next++ : COUNT + tile;
                }
            }
            RING_SIZE = next;
        }

        static int size(StructurePart role) {
            return switch (role) {
                case INDUCTION_RING -> RING_SIZE;
                case ENERGY_BRIDGE -> COUNT * 4;
                case PORT -> COUNT * 3;
                default -> throw new IllegalArgumentException("Unpacked corona part " + role);
            };
        }

        static int index(StructurePart role, int tile, int mode, int route, Direction face) {
            if (role == StructurePart.PORT) {
                // The three pages follow ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT.
                return tile + (mode >= 0 && mode < 3 ? mode : 0) * COUNT;
            }
            if (route == 0) return tile;
            int path = CoronaTracks.faceMask(role, route, face);
            if (role == StructurePart.INDUCTION_RING) return RING[tile][path];
            // A bridge runs only along the depth axis. End caps use plain connected metal.
            return tile + COUNT * (path == 0 ? 1 : path == 5 ? 2 : 3);
        }
    }
}
