package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/** A typed batch kept at one input. The amount is independent of the sample used for matching. */
record Shipment(Direction face, Object sample, long amount) {
    static Shipment of(Direction face, Object stack) {
        long amount = switch (stack) {
            case ItemStack i -> i.getCount();
            case FluidStack f -> f.getAmount();
            case ChemicalStack c -> c.getAmount();
            case Long e -> e;
            default -> 0L;
        };
        return new Shipment(face, stack, amount);
    }

    Shipment with(long size) {
        return new Shipment(face, sample, size);
    }

    Shipment copy(long size) {
        return new Shipment(face, switch (sample) {
            case ItemStack i -> i.copyWithCount(1);
            case FluidStack f -> f.copyWithAmount(1);
            case ChemicalStack c -> c.copyWithAmount(1);
            default -> 1L;
        }, size);
    }

    boolean same(Object obj) {
        return switch (sample) {
            case ItemStack i -> obj instanceof ItemStack other && ItemStack.isSameItemSameComponents(i,other);
            case FluidStack f -> obj instanceof FluidStack other && FluidStack.isSameFluidSameComponents(f,other);
            case ChemicalStack c -> obj instanceof ChemicalStack other && other.is(c.getChemical());
            default -> obj instanceof Long;
        };
    }

    String id() {
        return switch (sample) {
            case ItemStack i -> BuiltInRegistries.ITEM.getKey(i.getItem()).toString();
            case FluidStack f -> BuiltInRegistries.FLUID.getKey(f.getFluid()).toString();
            case ChemicalStack c -> c.getTypeRegistryName().toString();
            default -> "J";
        };
    }

    boolean matches(PipeConfig.Rule rule, HolderLookup.Provider lookup) {
        if ((rule.faces & (1 << face.ordinal())) == 0) return false;
        String filter = rule.filter;
        boolean match = filter.isEmpty();
        if (!match && filter.startsWith("#")) {
            var key = rule.key;
            match = switch (sample) {
                case ItemStack i -> i.is(TagKey.create(Registries.ITEM,key));
                case FluidStack f -> f.is(TagKey.create(Registries.FLUID,key));
                case ChemicalStack c -> c.is(TagKey.create(MekanismAPI.CHEMICAL_REGISTRY_NAME,key));
                default -> false;
            };
        } else if (!match) {
            match = switch (sample) {
                case ItemStack i -> rule.key.equals(BuiltInRegistries.ITEM.getKey(i.getItem()));
                case FluidStack f -> rule.key.equals(BuiltInRegistries.FLUID.getKey(f.getFluid()));
                case ChemicalStack c -> rule.key.equals(c.getTypeRegistryName());
                default -> false;
            };
        }
        if (match && !rule.exact.isEmpty()) {
            if (rule.exactSample == null) rule.exactSample = ItemStack.parse(lookup,rule.exact).orElse(ItemStack.EMPTY);
            match = sample instanceof ItemStack i && ItemStack.isSameItemSameComponents(i,rule.exactSample);
        }
        return match != rule.blacklist;
    }

    CompoundTag save(HolderLookup.Provider lookup) {
        var tag = new CompoundTag();
        tag.putInt("side",face.ordinal());
        tag.putLong("size",amount);
        switch(sample) {
            case ItemStack i -> tag.put("item",i.save(lookup));
            case FluidStack f -> tag.put("fluid",f.save(lookup));
            case ChemicalStack c -> tag.put("chemical",c.save(lookup));
            default -> tag.putBoolean("energy",true);
        }
        return tag;
    }

    static Shipment load(HolderLookup.Provider lookup, CompoundTag tag) {
        Object sample;
        if (tag.contains("item")) sample = ItemStack.parse(lookup,tag.getCompound("item")).orElseThrow();
        else if (tag.contains("fluid")) sample = FluidStack.parse(lookup,tag.getCompound("fluid")).orElseThrow();
        else if (tag.contains("chemical")) sample = ChemicalStack.parse(lookup,tag.getCompound("chemical")).orElseThrow();
        else if (tag.getBoolean("energy")) sample = 1L;
        else throw new IllegalArgumentException("Unknown pipeline content");
        return new Shipment(PipelineRouting.SIDES[tag.getInt("side")],sample,tag.getLong("size"));
    }
}
