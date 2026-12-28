package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import mekanism.api.text.ILangEntry;
import mekanism.common.block.attribute.AttributeStateFacing;
import mekanism.common.block.attribute.AttributeStateFacing.FacePlacementType;
import mekanism.common.block.attribute.Attributes;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.BlockTypeTile;
import mekanism.common.content.blocktype.BlockTypeTile.BlockTileBuilder;
import mekanism.common.item.block.ItemBlockTooltip;
import mekanism.common.lib.multiblock.MultiblockManager;
import mekanism.common.registration.impl.*;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.IEventBus;

/** Every family owns a manager and native cache; the same tile implementation never shares inventories across families. */
public final class ArmoryMegastructures {
    public static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    public static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final EnumMap<MegastructureKind, Family> FAMILIES = new EnumMap<>(MegastructureKind.class);
    public static final List<Part> PARTS = new ArrayList<>();
    static {
        for (MegastructureKind kind : MegastructureKind.values()) {
            Family family = new Family(kind);
            FAMILIES.put(kind, family);
            for (StructurePart role : StructurePart.values()) {
                if (kind.supports(role)) {
                    Part part = new Part(family, role);
                    family.parts.put(role, part); PARTS.add(part);
                }
            }
        }
    }

    public static Family family(MegastructureKind kind) { return FAMILIES.get(kind); }
    public static Part part(BlockState state) {
        if (state.getBlock() instanceof ArmoryStructureBlock block) return block.part;
        throw new IllegalArgumentException("Not an Armory multiblock part: " + state);
    }
    public static ILangEntry lang(String key) { return () -> "multiblock.mekanismarmory." + key; }
    public static void register(IEventBus bus) {
        ProcessingCache.register();
        ArmoryChemicals.CHEMICALS.register(bus); BLOCKS.register(bus); TILES.register(bus); MENUS.register(bus);
    }

    public static final class Family {
        public final MegastructureKind kind;
        public final EnumMap<StructurePart, Part> parts = new EnumMap<>(StructurePart.class);
        public final MultiblockManager<ArmoryMultiblockData> manager;
        public final ContainerTypeRegistryObject<ArmoryMultiblockMenu> menu;
        Family(MegastructureKind kind) {
            this.kind = kind;
            manager = new MultiblockManager<>("armory_" + kind.id, () -> new ArmoryMultiblockCache(kind), () -> new ArmoryStructureValidator(kind));
            menu = MENUS.register(kind.id, ArmoryMultiblockTile.class,
                  (id, inventory, tile) -> new ArmoryMultiblockMenu(menu(), id, inventory, tile));
        }
        public Part get(StructurePart role) { return parts.get(role); }
        private ContainerTypeRegistryObject<ArmoryMultiblockMenu> menu() { return menu; }
    }

    public static final class Part {
        public final Family family;
        public final StructurePart role;
        public final String id;
        public final BlockTypeTile<TileEntityMekanism> type;
        public final BlockRegistryObject<ArmoryStructureBlock, ItemBlockTooltip<ArmoryStructureBlock>> block;
        public TileEntityTypeRegistryObject<TileEntityMekanism> tile;

        Part(Family family, StructurePart role) {
            this.family = family; this.role = role; id = family.kind.blockId(role);
            var builder = BlockTileBuilder.<TileEntityMekanism>createBlock(() -> tile, lang("description." + id));
            if (role.internal) {
                builder.internalMultiblock().with(new AttributeStateFacing(BlockStateProperties.FACING, FacePlacementType.SELECTED_FACE));
            } else {
                builder.externalMultiblock().withGui(() -> family.menu, lang("name." + family.kind.id));
                if (role == StructurePart.ARRAY_EMITTER) {
                    builder.with(new AttributeStateFacing(BlockStateProperties.FACING, FacePlacementType.SELECTED_FACE));
                }
                if (role == StructurePart.PORT) builder.with(Attributes.ACTIVE);
                if (role == StructurePart.CONTROLLER || role == StructurePart.CASING) {
                    builder.withSound(switch (family.kind) {
                        case FUSION -> ArmorySounds.MACHINE_FUSION;
                        case CORONA -> ArmorySounds.MACHINE_CORONA;
                        case SYNTHESIS -> ArmorySounds.MACHINE_SYNTHESIS;
                        case CONDENSER -> ArmorySounds.MACHINE_CONDENSER;
                    });
                }
                if (role == StructurePart.CONTROLLER) {
                    builder.with(new AttributeStateFacing(BlockStateProperties.FACING, FacePlacementType.SELECTED_FACE));
                }
            }
            type = builder.build();
            block = BLOCKS.registerDetails(id, () -> new ArmoryStructureBlock(this));
            tile = TILES.<TileEntityMekanism>mekBuilder(block, (pos, state) -> role.internal
                        ? new ArmoryInternalTile(block, pos, state) : new ArmoryMultiblockTile(block, pos, state))
                  .clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
                  .withSimple(Capabilities.CONFIGURABLE).build();
        }
    }
    private ArmoryMegastructures() { }
}
