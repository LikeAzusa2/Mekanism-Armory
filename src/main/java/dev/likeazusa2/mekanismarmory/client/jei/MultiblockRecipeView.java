package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockData;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryChemicals;
import java.util.Arrays;
import java.util.List;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.registries.MekanismChemicals;
import mekanism.generators.common.registries.GeneratorsChemicals;
import net.minecraft.resources.ResourceLocation;

/** Like Mekanism's SPS viewer recipe, these describe existing fixed multiblock processes. */
public enum MultiblockRecipeView {
    FUSION(MegastructureKind.FUSION, "fusion", 1, ArmoryMultiblockData.FUSION_BASE),
    FUSION_CATALYZED(MegastructureKind.FUSION, "fusion_catalyzed", 200, ArmoryMultiblockData.FUSION_BOOST),
    SYNTHESIS(MegastructureKind.SYNTHESIS, "synthesis", 1, ArmoryMultiblockData.SYNTHESIS_ENERGY),
    CONDENSER(MegastructureKind.CONDENSER, "condenser", 200, ArmoryMultiblockData.CONDENSER_ENERGY),
    CORONA(MegastructureKind.CORONA, "corona", 6, ArmoryMultiblockData.CORONA_RATE);

    public static final Codec<MultiblockRecipeView> CODEC = Codec.STRING.comapFlatMap(name -> Arrays.stream(values())
          .filter(recipe -> recipe.name.equals(name)).findFirst().map(DataResult::success)
          .orElseGet(() -> DataResult.error(() -> "Unknown Armory multiblock recipe: " + name)), recipe -> recipe.name);

    public final MegastructureKind kind;
    public final String name;
    public final int ticks;
    public final long energyPerTick;

    MultiblockRecipeView(MegastructureKind kind, String name, int ticks, long energyPerTick) {
        this.kind = kind;
        this.name = name;
        this.ticks = ticks;
        this.energyPerTick = energyPerTick;
    }

    public ResourceLocation id() {
        return MekanismArmory.id("jei/multiblock/" + name);
    }

    public List<ChemicalStack> inputs() {
        return switch (this) {
            case FUSION -> List.of(GeneratorsChemicals.DEUTERIUM.asStack(50), GeneratorsChemicals.TRITIUM.asStack(50));
            case FUSION_CATALYZED -> List.of(GeneratorsChemicals.DEUTERIUM.asStack(10_000),
                  GeneratorsChemicals.TRITIUM.asStack(10_000), MekanismChemicals.ANTIMATTER.asStack(1));
            case SYNTHESIS -> List.of(MekanismChemicals.HYDROGEN.asStack(100));
            case CORONA -> List.of(ArmoryChemicals.DARK_MATTER.asStack(1));
            case CONDENSER -> List.of(MekanismChemicals.ANTIMATTER.asStack(1_000), MekanismChemicals.LITHIUM.asStack(10_000));
        };
    }

    public ChemicalStack output() {
        return switch (kind) {
            case FUSION, CORONA -> ChemicalStack.EMPTY;
            case SYNTHESIS -> MekanismChemicals.ANTIMATTER.asStack(1);
            case CONDENSER -> ArmoryChemicals.DARK_MATTER.asStack(1);
        };
    }

    public long energy() {
        return energyPerTick * ticks;
    }
}
