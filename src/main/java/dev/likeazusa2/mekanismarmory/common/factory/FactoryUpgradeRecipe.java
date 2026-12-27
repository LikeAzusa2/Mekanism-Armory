package dev.likeazusa2.mekanismarmory.common.factory;

import com.mojang.serialization.MapCodec;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock;
import java.util.ArrayList;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.attachments.containers.chemical.AttachedChemicals;
import java.util.Collections;
import java.util.List;
import mekanism.common.attachments.containers.item.AttachedItems;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tier.FactoryTier;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/** Preserve individual inputs/outputs (including blocked ones) instead of reinserting them as raw materials. */
public final class FactoryUpgradeRecipe extends ShapedRecipe {
    private final net.minecraft.world.level.block.Block target;
    private final net.minecraft.world.level.block.Block previous;
    private final int oldTanks, newTanks, shared;
    private final int previousSlots;
    private final int newSlots;
    private final int tail;
    // MekMM 1.4.2 attaches just the energy slot after the item lanes and nine
    // pigment tanks to its ultimate painting item. The placed tile has two slots and one tank.
    private final boolean legacyPainting;

    public FactoryUpgradeRecipe(ShapedRecipe recipe) {
        super(recipe.getGroup(), recipe.category(), recipe.pattern, recipe.getResultItem(null).copy(), recipe.showNotification());
        ItemStack result = recipe.getResultItem(null);
        if (getWidth() != 3 || getHeight() != 3 || result.getCount() != 1
              || !(result.getItem() instanceof BlockItem item)) {
            throw new IllegalArgumentException("Expected a 3x3 factory upgrade with a single factory output");
        }
        target=item.getBlock();
        var ext=FactoryExtension.of(target);
        legacyPainting=ext!=null && ext.rank()==ArmoryFactories.Rank.RADIANT && ext.process().equals("painting");
        if(ext!=null) {
            previous=ext.previous();
            previousSlots=ext.previousLanes()*ext.items()+ext.head();
            newSlots=ext.rank().lanes*ext.items()+ext.head();
            tail=ext.utilities()-ext.head();
            oldTanks=ext.chemicalCount(ext.previousLanes());
            newTanks=ext.chemicalCount(ext.rank().lanes);
            shared=ext.shared();
            return;
        }
        if(!(target instanceof AlloyBlock factory))throw new IllegalArgumentException("Unknown factory");
        previous=factory.rank.previous(factory.process);
        newTanks=1;
        oldTanks=0;
        shared=0;
        int stride = factory.process == FactoryType.SAWING ? 3 : 2;
        int lanes = factory.rank.previous(factory.process) instanceof AlloyBlock old ? old.rank.lanes : FactoryTier.ULTIMATE.processes;
        previousSlots = lanes * stride;
        newSlots = factory.rank.lanes * stride;
        tail = switch (factory.process) {
            case SAWING, SMELTING, ENRICHING, CRUSHING -> 1;
            default -> 2;
        };
    }

    private boolean valid(CraftingInput input) {
        if (input.width() != 3 || input.height() != 3 || !pattern.matches(input)) {
            return false;
        }
        ItemStack old = input.getItem(4);
        if (!old.is(previous.asItem())) {
            return false;
        }
        AttachedItems items = old.get(MekanismDataComponents.ATTACHED_ITEMS);
        int count=items==null ? 0 : items.containers().size();
        if(count!=0 && count!=previousSlots+tail && !(legacyPainting && count==previousSlots+1))return false;
        var chemicals=old.get(MekanismDataComponents.ATTACHED_CHEMICALS);
        if (chemicals==null || chemicals.containers().isEmpty() || oldTanks==0) return true;
        var tanks=chemicals.containers();
        return tanks.size()==oldTanks || (legacyPainting && tanks.size()==FactoryTier.ULTIMATE.processes
              && tanks.subList(1,tanks.size()).stream().allMatch(ChemicalStack::isEmpty));
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return valid(input);
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        if (!valid(input)) {
            return ItemStack.EMPTY;
        }
        ItemStack old = input.getItem(4);
        ItemStack result = old.transmuteCopy(target.asItem(), 1);
        AttachedItems contents = old.get(MekanismDataComponents.ATTACHED_ITEMS);
        if (contents != null && !contents.containers().isEmpty()) {
            List<ItemStack> slots = new ArrayList<>(Collections.nCopies(newSlots + tail, ItemStack.EMPTY));
            int count=contents.containers().size();
            for (int i = 0; i < count; i++) {
                // Align utility slots from the end so the battery always stays last.
                int index = i < previousSlots ? i : slots.size() - count + i;
                slots.set(index, contents.containers().get(i).copy());
            }
            result.set(MekanismDataComponents.ATTACHED_ITEMS, new AttachedItems(List.copyOf(slots)));
        }
        var chemicals=old.get(MekanismDataComponents.ATTACHED_CHEMICALS);
        if (chemicals!=null && !chemicals.containers().isEmpty()) {
            var tanks=new ArrayList<>(chemicals.containers());
            if(legacyPainting && tanks.size()>1)tanks.subList(1,tanks.size()).clear();
            while(tanks.size()<newTanks)tanks.add(tanks.size()-shared,ChemicalStack.EMPTY);
            result.set(MekanismDataComponents.ATTACHED_CHEMICALS,new AttachedChemicals(List.copyOf(tanks)));
        }
        return result;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryFactories.UPGRADE.get();
    }
    public static final class Serializer implements RecipeSerializer<FactoryUpgradeRecipe> {
        private static final MapCodec<FactoryUpgradeRecipe> CODEC = ShapedRecipe.Serializer.CODEC
              .xmap(FactoryUpgradeRecipe::new, recipe -> recipe);
        private static final StreamCodec<RegistryFriendlyByteBuf, FactoryUpgradeRecipe> STREAM_CODEC =
              ShapedRecipe.Serializer.STREAM_CODEC.map(FactoryUpgradeRecipe::new, recipe -> recipe);

        @Override
        public MapCodec<FactoryUpgradeRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, FactoryUpgradeRecipe> streamCodec() {
            return STREAM_CODEC;
        }
    }
}
