package dev.likeazusa2.mekanismarmory.common.factory;

import java.util.function.Predicate;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.chemical.ChemicalTanksBuilder;
import mekanism.common.attachments.containers.item.ItemSlotsBuilder;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.item.block.machine.ItemBlockFactory;
import mekanism.common.recipe.MekanismRecipeType;
import mekanism.common.recipe.lookup.cache.DoubleInputRecipeCache;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.ItemStack;

/** Portable factory contents use the same lane-major order as the block entity. */
final class FactoryContents {
    private FactoryContents() {
    }

    static void configure(ItemRegistryObject<ItemBlockFactory> holder, FactoryType type, ArmoryFactories.Rank rank) {
        int lanes=rank.lanes;
        var chemical = switch (type) {
            case COMPRESSING -> MekanismRecipeType.COMPRESSING;
            case PURIFYING -> MekanismRecipeType.PURIFYING;
            case INJECTING -> MekanismRecipeType.INJECTING;
            case INFUSING -> MekanismRecipeType.METALLURGIC_INFUSING;
            default -> null;
        };
        if (chemical != null) {
            long capacity = (type == FactoryType.INFUSING ? 1_000L : 210L) * lanes * FactoryStacking.scale(rank);
            holder.addAttachmentOnlyContainers(ContainerType.CHEMICAL, () -> {
                var builder=ChemicalTanksBuilder.builder();
                builder.addBasic(capacity,chemical,DoubleInputRecipeCache::containsInputB);
                return builder.build();
            });
        }
        holder.addAttachmentOnlyContainers(ContainerType.ITEM, () -> {
            Predicate<ItemStack> valid = switch (type) {
                case SMELTING -> stack -> MekanismRecipeType.SMELTING.getInputCache().containsInput(null, stack);
                case CRUSHING -> stack -> MekanismRecipeType.CRUSHING.getInputCache().containsInput(null, stack);
                case ENRICHING -> stack -> MekanismRecipeType.ENRICHING.getInputCache().containsInput(null, stack);
                case SAWING -> stack -> MekanismRecipeType.SAWING.getInputCache().containsInput(null, stack);
                case COMBINING -> stack -> MekanismRecipeType.COMBINING.getInputCache().containsInputA(null, stack);
                default -> stack -> chemical.getInputCache().containsInputA(null, stack);
            };
            var builder = ItemSlotsBuilder.builder().addBasicFactorySlots(lanes, valid, type == FactoryType.SAWING);
            switch (type) {
                case COMBINING -> builder.addInput(MekanismRecipeType.COMBINING, DoubleInputRecipeCache::containsInputB);
                case INFUSING -> builder.addInfusionFillOrConvertSlot(0);
                case INJECTING, COMPRESSING, PURIFYING -> builder.addChemicalFillOrConvertSlot(0);
                default -> { }
            }
            return builder.addEnergy().build();
        });
    }
}
