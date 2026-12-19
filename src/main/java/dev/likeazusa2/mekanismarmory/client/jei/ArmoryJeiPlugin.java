package dev.likeazusa2.mekanismarmory.client.jei;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.machine.GuiArmoryIndustry;
import dev.likeazusa2.mekanismarmory.client.multiblock.GuiArmoryMultiblock;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponDamageText;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRecipes;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaItems;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiClickableArea;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.ingredients.subtypes.ISubtypeInterpreter;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IExtraIngredientRegistration;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Loaded by JEI's client plugin discovery; common initialization never references this class. */
@JeiPlugin
public final class ArmoryJeiPlugin implements IModPlugin {
    public static final RecipeType<IndustryRecipeView> PRECISION = new RecipeType<>(
          MekanismArmory.id("precision_processor"), IndustryRecipeView.class);
    public static final RecipeType<IndustryRecipeView> ASSEMBLY = new RecipeType<>(
          MekanismArmory.id("ammunition_assembler"), IndustryRecipeView.class);
    public static final RecipeType<CanisterRecipeView> CANISTER_FILLING = new RecipeType<>(
          MekanismArmory.id("canister_filling"), CanisterRecipeView.class);
    private static final EnumMap<MegastructureKind, RecipeType<MultiblockRecipeView>> MULTIBLOCKS = new EnumMap<>(MegastructureKind.class);

    static {
        for (MegastructureKind kind : MegastructureKind.values()) {
            MULTIBLOCKS.put(kind, new RecipeType<>(MekanismArmory.id(kind.id), MultiblockRecipeView.class));
        }
    }

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, "jei_plugin");
    }

    @Override
    public void registerItemSubtypes(ISubtypeRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        MekanismJEI.registerItemSubtypes(registration, ArmoryItems.ITEMS.getEntries());
        MekanismJEI.registerItemSubtypes(registration, ArmoryIndustryRegistration.BLOCKS.getSecondaryEntries());
        registration.registerSubtypeInterpreter(ArmoryGunItems.NORMAL_MAGAZINE.get(), new MagazineSubtype(false));
        registration.registerSubtypeInterpreter(ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.get(), new MagazineSubtype(false));
        registration.registerSubtypeInterpreter(ArmoryPistolItems.STAR_MAGAZINE.get(), new MagazineSubtype(false));
        registration.registerSubtypeInterpreter(ArmorySniperItems.MEKA_SNIPER_MAGAZINE.get(), new MagazineSubtype(true));
    }

    @Override
    public void registerExtraIngredients(IExtraIngredientRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        registration.addExtraItemStacks(IndustryRecipeView.magazineRecipes().stream()
              .filter(recipe -> recipe.operation().equals("fill")).map(recipe -> recipe.outputs().getFirst().copy()).toList());
        registration.addExtraItemStacks(Arrays.stream(CanisterRecipeView.values()).map(CanisterRecipeView::output).toList());
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        var helper = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(
              new IndustryRecipeCategory(helper, PRECISION, ArmoryIndustryMachine.PRECISION, new ItemStack(ArmoryIndustryRegistration.PRECISION_PROCESSOR)),
              new IndustryRecipeCategory(helper, ASSEMBLY, ArmoryIndustryMachine.ASSEMBLER, new ItemStack(ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER)),
              new CanisterRecipeCategory(helper));
        for (MegastructureKind kind : MegastructureKind.values()) {
            registration.addRecipeCategories(new MultiblockRecipeCategory(helper, MULTIBLOCKS.get(kind), kind,
                  new ItemStack(ArmoryMegastructures.family(kind).get(dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CONTROLLER).block)));
        }
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        List<IndustryRecipeView> recipes = new ArrayList<>();
        var level = Minecraft.getInstance().level;
        if (level != null) {
            level.getRecipeManager().getAllRecipesFor(ArmoryIndustryRecipes.TYPE.get()).stream()
                  .map(IndustryRecipeView::from).forEach(recipes::add);
        }
        registration.addRecipes(PRECISION, recipes.stream().filter(recipe -> !recipe.assembler()).toList());
        recipes.addAll(IndustryRecipeView.magazineRecipes());
        registration.addRecipes(ASSEMBLY, recipes.stream().filter(IndustryRecipeView::assembler).toList());
        for (MegastructureKind kind : MegastructureKind.values()) {
            registration.addRecipes(MULTIBLOCKS.get(kind), Arrays.stream(MultiblockRecipeView.values())
                  .filter(recipe -> recipe.kind == kind).toList());
        }
        registration.addRecipes(CANISTER_FILLING, List.of(CanisterRecipeView.values()));
        registerDescriptions(registration);
    }

    private static void registerDescriptions(IRecipeRegistration registration) {
        for (var holder : ArmoryItems.ITEMS.getEntries()) {
            String path = BuiltInRegistries.ITEM.getKey(holder.value()).getPath();
            String key = "description.mekanismarmory." + (path.startsWith("module_") ? path.substring(7) : path);
            if (I18n.exists(key)) {
                registration.addItemStackInfo(new ItemStack(holder), Component.translatable(key));
            }
        }
        for (var block : List.of(ArmoryIndustryRegistration.PRECISION_PROCESSOR, ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER)) {
            String path = BuiltInRegistries.ITEM.getKey(block.asItem()).getPath();
            registration.addItemStackInfo(new ItemStack(block), Component.translatable("description.mekanismarmory." + path));
        }
        for (var part : ArmoryMegastructures.PARTS) {
            Component partDescription = Component.translatable("multiblock.mekanismarmory.description." + part.id);
            if (part.role == StructurePart.CONTROLLER) {
                registration.addItemStackInfo(new ItemStack(part.block), partDescription,
                      Component.translatable("jei.mekanismarmory.structure." + part.family.kind.id));
            } else {
                registration.addItemStackInfo(new ItemStack(part.block), partDescription);
            }
        }
        registration.addItemStackInfo(ArmoryItems.ATOMIC_EDGE.asStack(), WeaponDamageText.direct((float) AtomicEdgeItem.BASE_TOTAL_DAMAGE));
        ItemStack rifle = ArmoryGunItems.MEKA_RIFLE.asStack();
        registration.addItemStackInfo(rifle, WeaponDamageText.rifle(rifle));
        registration.addItemStackInfo(List.of(ArmoryPistolItems.MEKA_PISTOL.asStack(), ArmoryPistolItems.STAR_PULSE.asStack()),
              WeaponDamageText.pistol(0));
        registration.addItemStackInfo(List.of(ArmorySniperItems.MEKA_SNIPER.asStack(), ArmorySniperItems.STARPIERCER_ROUND.asStack()),
              WeaponDamageText.direct(SniperShotSpec.BASE_DAMAGE));
        registration.addItemStackInfo(ArmorySniperItems.NULLPOINT_ROUND.asStack(),
              WeaponDamageText.nullpoint());
        for (GunAmmoType ammo : GunAmmoType.values()) {
            registration.addItemStackInfo(ammo.round(), WeaponDamageText.rifleRound(ammo.mode()));
        }
        registration.addItemStackInfo(List.of(ArmoryGunItems.NORMAL_MAGAZINE.asStack(), ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.asStack(),
                    ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack(), ArmoryPistolItems.STAR_MAGAZINE.asStack()),
              Component.translatable("jei.mekanismarmory.info.magazines"));
        registration.addItemStackInfo(IndustryRecipeView.magazineRecipes().stream().filter(recipe -> recipe.operation().equals("fill"))
              .map(recipe -> recipe.outputs().getFirst().copy()).toList(), Component.translatable("jei.mekanismarmory.info.magazines"));
        registration.addItemStackInfo(ArmoryOmegaItems.ARMOR.stream().map(holder -> holder.asStack()).toList(),
              Component.translatable("jei.mekanismarmory.info.omega_upgrade"));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        registration.addRecipeCatalyst(new ItemStack(ArmoryIndustryRegistration.PRECISION_PROCESSOR), PRECISION);
        registration.addRecipeCatalyst(new ItemStack(ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER), ASSEMBLY);
        registration.addRecipeCatalyst(ArmoryGunItems.ACID_CANISTER.asStack(), CANISTER_FILLING);
        registration.addRecipeCatalyst(ArmoryGunItems.RADIATION_CANISTER.asStack(), CANISTER_FILLING);
        for (var part : ArmoryMegastructures.PARTS) {
            registration.addRecipeCatalyst(new ItemStack(part.block), MULTIBLOCKS.get(part.family.kind));
        }
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        registration.addGuiContainerHandler(GuiArmoryIndustry.class, new IGuiContainerHandler<GuiArmoryIndustry>() {
            @Override
            public Collection<IGuiClickableArea> getGuiClickableAreas(GuiArmoryIndustry screen, double mouseX, double mouseY) {
                if (screen.getWindowHovering(mouseX + screen.getGuiLeft(), mouseY + screen.getGuiTop()) != null) {
                    return List.of();
                }
                var type = screen.getMenu().getTileEntity().machine() == ArmoryIndustryMachine.PRECISION ? PRECISION : ASSEMBLY;
                return List.of(IGuiClickableArea.createBasic(87, 67, 25, 9, type));
            }
        });
        registration.addGuiContainerHandler(GuiArmoryMultiblock.class, new IGuiContainerHandler<GuiArmoryMultiblock>() {
            @Override
            public Collection<IGuiClickableArea> getGuiClickableAreas(GuiArmoryMultiblock screen, double mouseX, double mouseY) {
                if (screen.getWindowHovering(mouseX + screen.getGuiLeft(), mouseY + screen.getGuiTop()) != null) {
                    return List.of();
                }
                return List.of(IGuiClickableArea.createBasic(7, 112, 156, 8, MULTIBLOCKS.get(screen.getMenu().getTileEntity().kind())));
            }
        });
    }

    private record MagazineSubtype(boolean sniper) implements ISubtypeInterpreter<ItemStack> {
        @Override
        public Object getSubtypeData(ItemStack stack, UidContext context) {
            // Round counts do not create separate ingredients; ammunition identity must remain distinct in recipes too.
            if (stack.is(ArmoryPistolItems.STAR_MAGAZINE)) {
                return PistolState.rounds(stack) == 0 ? "empty" : "star_pulse";
            }
            if (sniper) {
                return SniperState.getRounds(stack) == 0 ? "empty" : SniperState.getAmmoType(stack).getSerializedName();
            }
            var type = GunState.getAmmoType(stack);
            return type == null ? "empty" : type.getSerializedName();
        }

        @Override
        @Deprecated
        public String getLegacyStringSubtypeInfo(ItemStack stack, UidContext context) {
            return getSubtypeData(stack, context).toString();
        }
    }
}
