package dev.likeazusa2.mekanismarmory.client.jei;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis;
import mekanism.client.recipe_viewer.type.RecipeViewerRecipeType;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary;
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
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.recipes.basic.BasicChemicalConversionRecipe;
import mekanism.api.recipes.basic.BasicEnrichingRecipe;
import mekanism.api.recipes.basic.BasicMetallurgicInfuserRecipe;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiClickableArea;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.ingredients.subtypes.ISubtypeInterpreter;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.IFocusFactory;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IExtraIngredientRegistration;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import mezz.jei.api.runtime.IRecipesGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;

/** Loaded by JEI's client plugin discovery; common initialization never references this class. */
@JeiPlugin
public final class ArmoryJeiPlugin implements IModPlugin {
    @Override
    public void onRuntimeAvailable(mezz.jei.api.runtime.IJeiRuntime runtime) {
        dev.likeazusa2.mekanismarmory.client.codex.CodexScreen.recipes = stack -> runtime.getRecipesGui().show(
              runtime.getJeiHelpers().getFocusFactory().createFocus(mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT,
                    mezz.jei.api.constants.VanillaTypes.ITEM_STACK, stack));
    }

    @Override
    public void onRuntimeUnavailable() {
        dev.likeazusa2.mekanismarmory.client.codex.CodexScreen.recipes = null;
    }

    public static final RecipeType<IndustryRecipeView> PRECISION = new RecipeType<>(
          MekanismArmory.id("precision_processor"), IndustryRecipeView.class);
    public static final RecipeType<IndustryRecipeView> ASSEMBLY = new RecipeType<>(
          MekanismArmory.id("ammunition_assembler"), IndustryRecipeView.class);
    public static final RecipeType<CanisterRecipeView> CANISTER_FILLING = new RecipeType<>(
          MekanismArmory.id("canister_filling"), CanisterRecipeView.class);
    public static final RecipeType<PipelineUpgradeView> PIPELINE_UPGRADE = new RecipeType<>(
          MekanismArmory.id("pipeline_upgrade"), PipelineUpgradeView.class);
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
        MekanismJEI.registerItemSubtypes(registration, FactoryCatalyst.ALL.stream().map(factory -> factory.item().builtInRegistryHolder()).toList());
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
              new CanisterRecipeCategory(helper),
              new UpgradeCategory<>(helper, PIPELINE_UPGRADE, PipelineUpgradeView.CODEC, PipelineUpgradeView.UPGRADES.getFirst()));
        for (MegastructureKind kind : MegastructureKind.values()) {
            registration.addRecipeCategories(new MultiblockRecipeCategory(helper, MULTIBLOCKS.get(kind), kind,
                  new ItemStack(ArmoryMegastructures.family(kind).get(dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CASING).block)));
        }
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        registration.addItemStackInfo(new ItemStack(PhaseRotary.CASING.get()), Component.translatable("rotary.armory.guide"));
        registration.addItemStackInfo(new ItemStack(Electrolysis.CASING.get()),
              Component.translatable("jei.mekanismarmory.info.electrolytic_array"));
        List<IndustryRecipeView> recipes = new ArrayList<>();
        var level = Minecraft.getInstance().level;
        if (level != null) {
            level.getRecipeManager().getAllRecipesFor(ArmoryIndustryRecipes.TYPE.get()).stream()
                  .map(IndustryRecipeView::from).forEach(recipes::add);
            // Mekanism already indexes all three native machine categories, including solid infusion sources.
            var manager = level.getRecipeManager();
            registerInfusionInfo(registration, manager, "radiance", "radiance", "radiant");
            registerInfusionInfo(registration, manager, "resonance", "polonium", "resonant");
            registerInfusionInfo(registration, manager, "phase", "antimatter", "phase");
            registerInfusionInfo(registration, manager, "singularity", "dark_matter", "singularity");
        }
        registration.addRecipes(PRECISION, recipes.stream().filter(recipe -> !recipe.assembler()).toList());
        recipes.addAll(IndustryRecipeView.magazineRecipes());
        registration.addRecipes(ASSEMBLY, recipes.stream().filter(IndustryRecipeView::assembler).toList());
        for (MegastructureKind kind : MegastructureKind.values()) {
            registration.addRecipes(MULTIBLOCKS.get(kind), Arrays.stream(MultiblockRecipeView.values())
                  .filter(recipe -> recipe.kind == kind).toList());
        }
        registration.addRecipes(CANISTER_FILLING, List.of(CanisterRecipeView.values()));
        if (mekanism.common.config.MekanismConfig.general.transmitterAlloyUpgrade.get()) {
            registration.addRecipes(PIPELINE_UPGRADE, PipelineUpgradeView.UPGRADES);
        }
        registerDescriptions(registration);
    }

    private static void registerInfusionInfo(IRecipeRegistration registration, RecipeManager manager, String chemical, String enrichment, String alloy) {
        String conversion = "chemical_conversion/" + chemical + "/";
        // Omit only the comparison if a pack removes a step or changes the one-to-one processing chain.
        if (!(recipe(manager, conversion + "from_item") instanceof BasicChemicalConversionRecipe direct)
              || !(recipe(manager, conversion + "from_enriched") instanceof BasicChemicalConversionRecipe concentrated)
              || !(recipe(manager, "enriching/enriched/" + enrichment) instanceof BasicEnrichingRecipe enriching)
              || !(recipe(manager, "metallurgic_infusing/alloy/" + alloy) instanceof BasicMetallurgicInfuserRecipe infusing)
              || infusing.perTickUsage() || infusing.isIncomplete()) {
            return;
        }
        var inputs = enriching.getInput().getRepresentations();
        if (inputs.size() != 1) {
            return;
        }
        ItemStack raw = inputs.getFirst();
        ItemStack enriched = enriching.getOutputRaw();
        ItemStack product = infusing.getOutputRaw();
        ChemicalStack normal = direct.getOutputRaw();
        ChemicalStack rich = concentrated.getOutputRaw();
        var medium = infusing.getChemicalInput();
        if (raw.getCount() != 1 || enriched.getCount() != 1 || product.getCount() != 1 || !direct.test(raw)
              || !concentrated.test(enriched) || !ChemicalStack.isSameChemical(normal, rich) || !medium.testType(normal)) {
            return;
        }
        Component info = Component.translatable("jei.mekanismarmory.info.alloy_infusion", raw.getHoverName(), normal.getAmount(),
              normal.getTextComponent(), enriched.getHoverName(), rich.getAmount(), product.getHoverName(), medium.amount());
        registration.addItemStackInfo(List.of(raw.copy(), enriched.copy(), product.copy()), info);
        registration.addIngredientInfo(normal.copyWithAmount(medium.amount()), MekanismJEI.TYPE_CHEMICAL, info);
    }

    private static Recipe<?> recipe(RecipeManager manager, String path) {
        var holder = manager.byKey(MekanismArmory.id(path));
        return holder.isPresent() ? holder.get().value() : null;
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
            if (part.role == StructurePart.CONTROLLER) continue;
            Component partDescription = Component.translatable("multiblock.mekanismarmory.description." + part.id);
            if (part.role == StructurePart.CASING) {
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
        registration.addRecipeCatalyst(PhaseRotary.CASING.get().asItem(), MekanismJEI.genericRecipeType(RecipeViewerRecipeType.CONDENSENTRATING),
              MekanismJEI.genericRecipeType(RecipeViewerRecipeType.DECONDENSENTRATING));
        registration.addRecipeCatalyst(Electrolysis.CASING.get().asItem(), MekanismJEI.genericRecipeType(RecipeViewerRecipeType.SEPARATING));
        FactoryCatalyst.ALL.forEach(factory -> factory.registerCatalyst(registration));
        if(net.neoforged.fml.ModList.get().isLoaded("mekmm"))MoreCatalysts.register(registration);
        for (var part : ArmoryMegastructures.PARTS) {
            if (part.role == StructurePart.CONTROLLER) continue;
            registration.addRecipeCatalyst(new ItemStack(part.block), MULTIBLOCKS.get(part.family.kind));
        }
    }

    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        if (!MekanismJEI.shouldLoad()) return;
        var helper = registration.getTransferHelper();
        registration.addRecipeTransferHandler(new IndustryTransferHandler(ArmoryIndustryRegistration.PRECISION_MENU.get(), PRECISION, helper), PRECISION);
        registration.addRecipeTransferHandler(new IndustryTransferHandler(ArmoryIndustryRegistration.ASSEMBLER_MENU.get(), ASSEMBLY, helper), ASSEMBLY);
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        if (!MekanismJEI.shouldLoad()) {
            return;
        }
        PipelineGhostHandler.register(registration);
        registration.addGuiContainerHandler(GuiArmoryIndustry.class, new IGuiContainerHandler<GuiArmoryIndustry>() {
            @Override
            public Collection<IGuiClickableArea> getGuiClickableAreas(GuiArmoryIndustry screen, double mouseX, double mouseY) {
                if (screen.getWindowHovering(mouseX + screen.getGuiLeft(), mouseY + screen.getGuiTop()) != null) {
                    return List.of();
                }
                var type = screen.getMenu().getTileEntity().machine() == ArmoryIndustryMachine.PRECISION ? PRECISION : ASSEMBLY;
                return List.of(IGuiClickableArea.createBasic(GuiArmoryIndustry.PROGRESS_X, GuiArmoryIndustry.PROGRESS_Y, 25, 9, type));
            }
        });
        registration.addGuiContainerHandler(GuiArmoryMultiblock.class, new IGuiContainerHandler<GuiArmoryMultiblock>() {
            @Override
            public Collection<IGuiClickableArea> getGuiClickableAreas(GuiArmoryMultiblock screen, double mouseX, double mouseY) {
                var panel = screen.recipePanel();
                // Follow the actual recipe readout. Corona reserves its right side for cooldown.
                if (panel == null || !panel.visible || mouseX < panel.getRelativeX() || mouseX >= panel.getRelativeRight()
                      || mouseY < panel.getRelativeY() || mouseY >= panel.getRelativeBottom()
                      || screen.getWindowHovering(mouseX + screen.getGuiLeft(), mouseY + screen.getGuiTop()) != null) {
                    return List.of();
                }
                var kind = screen.getMenu().getTileEntity().kind();
                var bounds = new Rect2i(panel.getRelativeX(), panel.getRelativeY(), panel.getWidth(), panel.getHeight());
                // Vanilla places the tooltip 12 px to the right of the cursor, with a 4 px border.
                boolean showHint = kind != MegastructureKind.CORONA
                      || mouseX + 16 + Minecraft.getInstance().font.width(MultiblockRecipeArea.HINT) <= panel.getRelativeRight();
                return List.of(new MultiblockRecipeArea(bounds, MULTIBLOCKS.get(kind), showHint));
            }
        });
    }

    private record MultiblockRecipeArea(Rect2i getArea, RecipeType<?> type, boolean isTooltipEnabled) implements IGuiClickableArea {
        private static final Component HINT = Component.translatable("jei.tooltip.show.recipes");

        @Override
        public void onClick(IFocusFactory focusFactory, IRecipesGui recipesGui) {
            recipesGui.showTypes(List.of(type));
        }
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
