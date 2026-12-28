package dev.likeazusa2.mekanismarmory.common.factory;

import com.jerry.mekaf.common.block.prefab.BlockAdvancedFactoryMachine.BlockAdvancedFactory;
import com.jerry.mekaf.common.content.blocktype.AdvancedFactory;
import com.jerry.mekaf.common.content.blocktype.AdvancedFactoryType;
import com.jerry.mekaf.common.tile.factory.*;
import com.jerry.mekmm.common.block.prefab.BlockMoreFactoryMachine.BlockMoreMachineFactory;
import com.jerry.mekmm.common.content.blocktype.MoreMachineFactory;
import com.jerry.mekmm.common.content.blocktype.MoreMachineFactoryType;
import com.jerry.mekmm.common.tile.factory.*;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import java.util.List;
import mekanism.api.math.MathUtils;
import mekanism.api.text.EnumColor;
import mekanism.common.MekanismLang;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.chemical.ChemicalTanksBuilder;
import mekanism.common.attachments.containers.fluid.FluidTanksBuilder;
import mekanism.common.attachments.containers.item.ItemSlotsBuilder;
import mekanism.common.block.attribute.AttributeEnergy;
import mekanism.common.block.attribute.AttributeGui;
import mekanism.common.block.prefab.BlockTile;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.BlockType;
import mekanism.common.item.block.ItemBlockTooltip;
import mekanism.common.registration.impl.*;
import mekanism.common.tier.FactoryTier;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Loaded only with MekMM. Delegate recipe selection, side config and processing to the original tile implementations. */
final class MoreFactories {
    private interface Maker {
        TileEntityConfigurableMachine create(Holder<Block> block, BlockPos pos, BlockState state);
    }

    static void register(BlockDeferredRegister blocks, TileEntityTypeDeferredRegister tiles) {
        for (Rank rank : Rank.values()) {
            for (var type : AdvancedFactoryType.values()) {
                Maker maker=switch(type) {
                    case OXIDIZING, PIGMENT_EXTRACTING -> TileEntityItemStackToChemicalStackFactory::new;
                    case WASHING -> TileEntityWashingFactory::new;
                    case CRYSTALLIZING -> TileEntityCrystallizingFactory::new;
                    case PRESSURISED_REACTING -> TileEntityPressurizedReactingFactory::new;
                    case LIQUIFYING -> TileEntityLiquifyingFactory::new;
                    case DISSOLVING -> TileEntityDissolvingFactory::new;
                    case CENTRIFUGING -> TileEntityCentrifugingFactory::new;
                    case PAINTING -> TileEntityPaintingFactory::new;
                };
                new MoreFactories(blocks,tiles,new FactoryExtension(rank,type.getRegistryNameComponent()),type,maker);
            }
            for (var type : MoreMachineFactoryType.values()) {
                Maker maker=switch(type) {
                    case RECYCLING -> Recycling::new;
                    case PLANTING_STATION -> TileEntityPlantingFactory::new;
                    case CNC_STAMPING -> TileEntityStampingFactory::new;
                    case CNC_LATHING,CNC_ROLLING_MILL -> TileEntityMoreMachineItemStackToItemStackFactory::new;
                    case PRESSING -> TileEntityPressingFactory::new;
                    case REPLICATING -> TileEntityReplicatingFactory::new;
                };
                new MoreFactories(blocks,tiles,new FactoryExtension(rank,type.getRegistryNameComponent()),type,maker);
            }
        }
    }

    private static final class Recycling extends TileEntityRecyclingFactory {
        Recycling(Holder<Block> block,BlockPos pos,BlockState state) {
            super(block,pos,state);
            for(int i=0;i<outputHandlers.length;i++) {
                var out=mekanism.api.recipes.outputs.OutputHelper.getOutputHandler(outputSlots.get(i),
                      mekanism.api.recipes.cache.CachedRecipe.OperationTracker.RecipeError.NOT_ENOUGH_OUTPUT_SPACE);
                outputHandlers[i]=new mekanism.api.recipes.outputs.IOutputHandler<>() {
                    public void calculateOperationsCanSupport(mekanism.api.recipes.cache.CachedRecipe.OperationTracker tracker,
                          com.jerry.mekmm.api.recipes.RecyclerRecipe.ChanceOutput result) {
                        out.calculateOperationsCanSupport(tracker,result.getMaxChanceOutput());
                    }
                    public void handleOutput(com.jerry.mekmm.api.recipes.RecyclerRecipe.ChanceOutput result,int count) {
                        int amount=0;
                        ItemStack sample=result.getMaxChanceOutput();
                        for(int j=0;j<count;j++)amount+=(j==0?result.getChanceOutput():result.nextChanceOutput()).getCount();
                        if(amount>0)out.handleOutput(sample.copyWithCount(amount),1);
                    }
                };
            }
        }
    }

    private final TileEntityTypeRegistryObject<TileEntityConfigurableMachine> tile;

    private MoreFactories(BlockDeferredRegister blocks,TileEntityTypeDeferredRegister tiles,FactoryExtension spec,Enum<?> type,Maker maker) {
        var block = blocks.<BlockTile<?,?>,ItemBlockTooltip<BlockTile<?,?>>>register(spec.rank().prefix+spec.suffix(),
              ()->create(spec,type), (b,properties)->new ItemBlockTooltip<>(b, true, spec.groupedInputs()
                    ? properties.component(mekanism.common.registries.MekanismDataComponents.SORTING,true) : properties) {
                  @Override public Component getName(ItemStack stack) {
                      return Component.translatable(getDescriptionId(stack)).withColor(spec.rank().color);
                  }

                  @Override
                  protected void addTypeDetails(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                      tooltip.add(MekanismLang.FACTORY_TYPE.translateColored(EnumColor.INDIGO, EnumColor.GRAY, type));
                      super.addTypeDetails(stack, context, tooltip, flag);
                  }
              });
        FactoryExtension.BLOCKS.put(spec,block);
        block.forItemHolder(item->{
            int lanes=spec.rank().lanes;
            item.addAttachmentOnlyContainers(ContainerType.ITEM,
                  ()->ItemSlotsBuilder.builder().addBasic(lanes*spec.items()+spec.utilities()).build());
            if (spec.chemicalCount(lanes)>0) item.addAttachmentOnlyContainers(ContainerType.CHEMICAL,()->{
                var builder=ChemicalTanksBuilder.builder();
                for(int i=0;i<spec.chemicalCount(lanes);i++)builder.addBasic(10_000L*lanes*FactoryStacking.scale(spec.rank()));
                return builder.build();
            });
            if(spec.fluid())item.addAttachmentOnlyContainers(ContainerType.FLUID,
                  ()->FluidTanksBuilder.builder().addBasic(10_000*lanes*FactoryStacking.scale(spec.rank())).build());
        });
        tile=tiles.<TileEntityConfigurableMachine>mekBuilder(block,(pos,state)->{
            var machine=maker.create(block,pos,state);
            FactoryControl.get(machine);
            return machine;
        }).clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
              .withSimple(Capabilities.CONFIG_CARD).build();
    }

    private static void placed(net.minecraft.world.level.Level level,BlockPos pos,net.minecraft.world.entity.LivingEntity placer) {
        if(!level.isClientSide && level.getBlockEntity(pos) instanceof TileEntityConfigurableMachine machine) {
            var radio=FactoryControl.get(machine).radio;
            if(!radio.canEdit(placer==null?null:placer.getUUID())) {
                radio.read(new net.minecraft.nbt.CompoundTag());
                machine.setChanged();
            }
        }
    }

    private BlockTile<?,?> create(FactoryExtension spec,Enum<?> type) {
        BlockTile<?,?> block;
        if(type instanceof AdvancedFactoryType advanced) {
            var factory=AdvancedFactory.AdvancedFactoryBuilder.createAdvancedFactory(()->tile,advanced,FactoryTier.ULTIMATE).build();
            configure(spec,factory);
            block=new BlockAdvancedFactory<>(factory) {
                @Override public void setPlacedBy(net.minecraft.world.level.Level level,BlockPos pos,BlockState state,
                      net.minecraft.world.entity.LivingEntity placer,ItemStack stack) {
                    super.setPlacedBy(level,pos,state,placer,stack);
                    placed(level,pos,placer);
                }
            };
        } else {
            var factory=MoreMachineFactory.MoreMachineFactoryBuilder.createMoreMachineFactory(()->tile,(MoreMachineFactoryType)type,FactoryTier.ULTIMATE).build();
            configure(spec,factory);
            block=new BlockMoreMachineFactory<>(factory) {
                @Override public void setPlacedBy(net.minecraft.world.level.Level level,BlockPos pos,BlockState state,
                      net.minecraft.world.entity.LivingEntity placer,ItemStack stack) {
                    super.setPlacedBy(level,pos,state,placer,stack);
                    placed(level,pos,placer);
                }
            };
        }
        FactoryExtension.TYPES.put(block,spec);
        return block;
    }

    private static void configure(FactoryExtension spec,BlockType type) {
        FactoryStacking.configure(type);
        AttributeEnergy original=type.get(AttributeEnergy.class);
        type.add(new AttributeGui(()->ArmoryFactories.MENU,null),new AttributeEnergy(original::getUsage,()->MathUtils.clampToLong(
              (double)original.getConfigStorage()/FactoryTier.ULTIMATE.processes*spec.rank().lanes*FactoryStacking.scale(spec.rank()))));
    }
}
