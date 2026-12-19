package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryMagazineOperations;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import mekanism.common.inventory.slot.BasicInventorySlot;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

/** A display snapshot, built from loaded recipes or the actual magazine operation planner. */
public record IndustryRecipeView(ResourceLocation id, boolean assembler, List<List<ItemStack>> inputs,
      List<ItemStack> outputs, int ticks, String operation) {
    public static final Codec<IndustryRecipeView> CODEC = RecordCodecBuilder.create(instance -> instance.group(
          ResourceLocation.CODEC.fieldOf("id").forGetter(IndustryRecipeView::id),
          Codec.BOOL.fieldOf("assembler").forGetter(IndustryRecipeView::assembler),
          ItemStack.CODEC.listOf().listOf().fieldOf("inputs").forGetter(IndustryRecipeView::inputs),
          ItemStack.CODEC.listOf().fieldOf("outputs").forGetter(IndustryRecipeView::outputs),
          Codec.intRange(1, 100_000).fieldOf("ticks").forGetter(IndustryRecipeView::ticks),
          Codec.STRING.fieldOf("operation").forGetter(IndustryRecipeView::operation)
    ).apply(instance, IndustryRecipeView::new));

    public IndustryRecipeView {
        inputs = inputs.stream().map(stacks -> stacks.stream().map(ItemStack::copy).toList()).toList();
        outputs = outputs.stream().map(ItemStack::copy).toList();
    }

    public ArmoryIndustryMachine machine() {
        return assembler ? ArmoryIndustryMachine.ASSEMBLER : ArmoryIndustryMachine.PRECISION;
    }

    public long energy() {
        return ticks * machine().energyPerTick;
    }

    public static IndustryRecipeView from(RecipeHolder<ArmoryIndustryRecipe> holder) {
        ArmoryIndustryRecipe recipe = holder.value();
        return new IndustryRecipeView(holder.id(), recipe.machine() == ArmoryIndustryMachine.ASSEMBLER,
              recipe.inputs().stream().map(input -> Arrays.stream(input.getItems())
                    .map(stack -> stack.copyWithCount(input.count())).toList()).toList(),
              List.of(recipe.result()), recipe.ticks(), "processing");
    }

    public static List<IndustryRecipeView> magazineRecipes() {
        List<IndustryRecipeView> recipes = new ArrayList<>();
        for (GunAmmoType type : GunAmmoType.values()) {
            addMagazine(recipes, "rifle/" + type.getSerializedName(), ArmoryGunItems.NORMAL_MAGAZINE.asStack(),
                  type.round().copyWithCount(GunMagazineItem.CAPACITY));
        }
        for (GunAmmoType type : GunAmmoType.values()) {
            addMagazine(recipes, "rifle_high_capacity/" + type.getSerializedName(), ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.asStack(),
                  type.round().copyWithCount(GunMagazineItem.HIGH_CAPACITY));
        }
        for (SniperAmmoType type : SniperAmmoType.values()) {
            addMagazine(recipes, "sniper/" + type.getSerializedName(), ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack(),
                  new ItemStack(type.getRoundItem(), SniperMagazineItem.CAPACITY));
        }
        addMagazine(recipes, "pistol/star_pulse", ArmoryPistolItems.STAR_MAGAZINE.asStack(),
              ArmoryPistolItems.STAR_PULSE.asStack().copyWithCount(PistolState.CAPACITY));
        return List.copyOf(recipes);
    }

    private static void addMagazine(List<IndustryRecipeView> recipes, String name, ItemStack magazine, ItemStack rounds) {
        List<BasicInventorySlot> slots = List.of(BasicInventorySlot.at(stack -> true, null, 0, 0),
              BasicInventorySlot.at(stack -> true, null, 0, 0));
        slots.getFirst().setStack(magazine.copy());
        slots.get(1).setStack(rounds.copy());
        var fill = ArmoryMagazineOperations.plan(ArmoryMagazineOperations.FILL, slots);
        if (fill == null) {
            throw new IllegalStateException("No magazine fill plan for " + name);
        }
        recipes.add(new IndustryRecipeView(MekanismArmory.id("jei/fill/" + name), true,
              fill.ingredients().stream().filter(stack -> !stack.isEmpty()).map(List::of).toList(),
              fill.outputs().stream().filter(stack -> !stack.isEmpty()).toList(), fill.ticks(), "fill"));
        slots.getFirst().setStack(fill.outputs().getFirst().copy());
        slots.get(1).setEmpty();
        var unload = ArmoryMagazineOperations.plan(ArmoryMagazineOperations.UNLOAD, slots);
        if (unload == null) {
            throw new IllegalStateException("No magazine unload plan for " + name);
        }
        recipes.add(new IndustryRecipeView(MekanismArmory.id("jei/unload/" + name), true,
              List.of(List.of(slots.getFirst().getStack())), unload.outputs(), unload.ticks(), "unload"));
    }
}
