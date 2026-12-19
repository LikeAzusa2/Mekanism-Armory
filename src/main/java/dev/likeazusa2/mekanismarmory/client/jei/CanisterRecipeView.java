package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.GunCanisterItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import java.util.Arrays;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Viewer-only full-canister examples of the existing chemical transfer interaction. */
public enum CanisterRecipeView {
    ACID("acid", ArmoryGunItems.ACID_CANISTER),
    RADIATION("radiation", ArmoryGunItems.RADIATION_CANISTER);

    public static final Codec<CanisterRecipeView> CODEC = Codec.STRING.comapFlatMap(name -> Arrays.stream(values())
          .filter(recipe -> recipe.name.equals(name)).findFirst().map(DataResult::success)
          .orElseGet(() -> DataResult.error(() -> "Unknown Armory canister filling recipe: " + name)), recipe -> recipe.name);

    private final String name;
    private final ItemRegistryObject<GunCanisterItem> canister;

    CanisterRecipeView(String name, ItemRegistryObject<GunCanisterItem> canister) {
        this.name = name;
        this.canister = canister;
    }

    public ResourceLocation id() {
        return MekanismArmory.id("jei/canister_filling/" + name);
    }

    public ItemStack input() {
        return canister.asStack();
    }

    public ChemicalStack chemical() {
        GunCanisterItem item = canister.get();
        return new ChemicalStack(item.acceptedChemical(), item.capacity());
    }

    public ItemStack output() {
        ItemStack stack = input();
        // Populate the real native attachment. This is an example, not a rate-limited live transfer.
        ContainerType.CHEMICAL.createContainer(stack, 0).setStack(chemical());
        return stack;
    }
}
