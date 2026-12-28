package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import mekanism.common.registration.impl.BlockRegistryObject;
import mekanism.common.tier.FactoryTier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.block.Block;

/** Metadata shared by both optional families without resolving any optional classes. */
public record FactoryExtension(Rank rank, String process) {
    static final Map<FactoryExtension,BlockRegistryObject<?,?>> BLOCKS = new LinkedHashMap<>();
    static final Map<Block,FactoryExtension> TYPES = new IdentityHashMap<>();

    public static FactoryExtension of(Block block) { return TYPES.get(block); }
    public static java.util.Set<FactoryExtension> all() {return java.util.Collections.unmodifiableSet(BLOCKS.keySet());}
    public static void display(CreativeModeTab.Output out) {
        Rank[] ranks = Rank.values();
        BLOCKS.keySet().stream().map(FactoryExtension::process).distinct().forEachOrdered(process -> {
            for (Rank rank : ranks) out.accept(BLOCKS.get(new FactoryExtension(rank, process)));
        });
    }
    public String suffix() { return "_" + process + "_factory"; }
    public Block block() { return BLOCKS.get(this).value(); }
    public Block previous() {
        return rank==Rank.RADIANT ? BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("mekmm","ultimate"+suffix()))
              : new FactoryExtension(Rank.values()[rank.ordinal()-1],process).block();
    }
    public int previousLanes() {return rank==Rank.RADIANT ? FactoryTier.ULTIMATE.processes : Rank.values()[rank.ordinal()-1].lanes;}
    public boolean dual() {return process.equals("planting");}
    public boolean instant() {return process.equals("centrifuging") || process.equals("washing");}
    public boolean groupedInputs() {return instant() || process.equals("crystallizing");}
    public int items() {
        return switch (process) {
            case "centrifuging","washing" -> 0;
            case "crystallizing","oxidizing","dissolving","pigment_extracting" -> 1;
            case "planting" -> 3;
            default -> 2;
        };
    }
    public int head() {return process.equals("liquifying") ? 2 : 0;}
    public int utilities() {
        return switch(process) {
            case "washing","liquifying","pressing" -> 3;
            case "dissolving","painting","planting","replicating","stamping" -> 2;
            default -> 1;
        };
    }
    public int chemicals() {
        return switch (process) {
            case "centrifuging","washing" -> 2;
            case "crystallizing","oxidizing","dissolving","pigment_extracting" -> 1;
            default -> 0;
        };
    }
    public int shared() {
        return switch(process) {
            case "painting","dissolving","planting","replicating" -> 1;
            case "pressurised_reacting" -> 2;
            default -> 0;
        };
    }
    public boolean fluid() {return switch(process) {
        case "liquifying","pressurised_reacting","washing" -> true;
        default -> false;
    };}
    public int chemicalCount(int lanes) {return lanes*chemicals()+shared();}
}
