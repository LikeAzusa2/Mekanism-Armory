package dev.likeazusa2.mekanismarmory.mixin;

import mekanism.api.chemical.IChemicalTank;
import mekanism.api.recipes.cache.ItemStackConstantChemicalToObjectCachedRecipe.ChemicalUsageMultiplier;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value=TileEntityItemStackChemicalToItemStackFactory.class,remap=false)
public interface FactoryTankAccess {
    @Accessor("chemicalTank") void armory$tank(IChemicalTank tank);
    @Accessor("chemicalUsageMultiplier") ChemicalUsageMultiplier armory$usage();
    @Mutable @Accessor("chemicalUsageMultiplier") void armory$usage(ChemicalUsageMultiplier usage);
}
