package dev.likeazusa2.mekanismarmory.common.recipe;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRecipes;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.core.Holder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;

/** Quantities are whole cycles, including the standard condenser cycle shared by the lunar array. */
public record PlantRecipe(MegastructureKind machine, List<Port> inputs, Optional<Port> output,
                          long energyPerTick, int ticks, int lunarTicks, Optional<Boost> catalyst) implements StationRecipe {
    private static final Codec<Integer> DURATION = Codec.intRange(1, 100_000);
    private static final Codec<Long> POWER = positive(Long.MAX_VALUE / 10_000_000L);

    private static Codec<Long> positive(long max) {
        return Codec.LONG.validate(n -> n > 0 && n <= max ? DataResult.success(n)
              : DataResult.error(() -> "Expected value between 1 and " + max));
    }

    public record Port(Holder<Chemical> holder, long amount) {
        static final Codec<Port> CODEC = RecordCodecBuilder.create(i -> i.group(
              ChemicalStack.CHEMICAL_NON_EMPTY_HOLDER_CODEC.fieldOf("id").forGetter(Port::holder),
              positive(Integer.MAX_VALUE).fieldOf("amount").forGetter(Port::amount)
        ).apply(i, Port::new));

        public Chemical chemical() { return holder.value(); }
        public ChemicalStack stack() { return stack(1); }
        public ChemicalStack stack(long count) { return new ChemicalStack(holder, amount * count); }
    }

    public record Boost(Port input, int ticks, long energyPerTick) {
        static final Codec<Boost> CODEC = RecordCodecBuilder.create(i -> i.group(
              Port.CODEC.fieldOf("input").forGetter(Boost::input), DURATION.fieldOf("ticks").forGetter(Boost::ticks),
              POWER.fieldOf("energy_per_tick").forGetter(Boost::energyPerTick)
        ).apply(i, Boost::new));
    }

    public static final MapCodec<PlantRecipe> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
          Codec.STRING.xmap(s -> MegastructureKind.valueOf(s.toUpperCase(Locale.ROOT)), k -> k.name().toLowerCase(Locale.ROOT))
                .fieldOf("machine").forGetter(PlantRecipe::machine),
          Port.CODEC.listOf().fieldOf("inputs").forGetter(PlantRecipe::inputs),
          Port.CODEC.optionalFieldOf("output").forGetter(PlantRecipe::output),
          POWER.fieldOf("energy_per_tick").forGetter(PlantRecipe::energyPerTick),
          DURATION.fieldOf("ticks").forGetter(PlantRecipe::ticks),
          Codec.intRange(0, 100_000).optionalFieldOf("lunar_ticks", 0).forGetter(PlantRecipe::lunarTicks),
          Boost.CODEC.optionalFieldOf("catalyst").forGetter(PlantRecipe::catalyst)
    ).apply(i, PlantRecipe::new));

    public PlantRecipe {
        inputs = List.copyOf(inputs);
        boolean condenser = machine == MegastructureKind.CONDENSER;
        boolean fusion = machine == MegastructureKind.FUSION;
        if (inputs.size() != (condenser || fusion ? 2 : 1)
              || output.isPresent() != (condenser || machine == MegastructureKind.SYNTHESIS)
              || !fusion && catalyst.isPresent() || !condenser && lunarTicks != 0
              || (fusion || machine == MegastructureKind.SYNTHESIS) && ticks != 1) {
            throw new IllegalArgumentException("Invalid ports or duration for " + machine);
        }
        if (condenser && (lunarTicks < 1 || lunarTicks > ticks || inputs.getFirst().amount % ticks != 0
              || inputs.get(1).amount % ticks != 0)) {
            throw new IllegalArgumentException("Condenser inputs must divide into whole paid ticks and 1 <= lunar_ticks <= ticks");
        }
    }

    public Port primary() { return inputs.getFirst(); }
    public Port secondary() { return inputs.get(1); }
    public Port product() { return output.orElseThrow(); }
    public long energy() { return energyPerTick * ticks; }
    @Override public RecipeSerializer<?> getSerializer() { return ArmoryIndustryRecipes.PLANT_SERIALIZER.get(); }
    @Override public RecipeType<?> getType() { return ArmoryIndustryRecipes.PLANT.get(); }
}
