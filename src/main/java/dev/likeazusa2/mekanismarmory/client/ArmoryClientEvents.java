package dev.likeazusa2.mekanismarmory.client;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.GunInputHandler;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.item.MultiblockBuilderItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponDamageText;
import mekanism.api.text.EnumColor;
import mekanism.client.key.MekKeyHandler;
import mekanism.client.key.MekanismKeyHandler;
import mekanism.common.MekanismLang;
import mekanism.common.content.gear.IModuleContainerItem;
import mekanism.common.registries.MekanismItems;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import mekanism.common.util.StorageUtils;
import net.minecraft.world.item.Item;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.GatherSkippedAttributeTooltipsEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class ArmoryClientEvents {
    @SubscribeEvent
    public static void distillationRecipes(net.neoforged.neoforge.client.event.RecipesUpdatedEvent event) {
        dev.likeazusa2.mekanismarmory.common.recipe.StationRecipes.invalidate(event.getRecipeManager());
        dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.invalidate(event.getRecipeManager());
        dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellRecipes.invalidate(event.getRecipeManager());
        dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorRecipes.invalidate(event.getRecipeManager());
    }

    private ArmoryClientEvents() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void appendOmegaTooltip(ItemTooltipEvent event) {
        if (event.getItemStack().getItem() instanceof OmegaArmorItem) {
            var tooltip = event.getToolTip();
            // Native storage, module and attribute lines have already been gathered. Keep them intact and
            // place the Omega lore in its own final section.
            tooltip.add(CommonComponents.EMPTY);
            tooltip.add(Component.translatable("tooltip.mekanismarmory.omega_dark_matter").withStyle(ChatFormatting.RED));
        }
    }

    @SubscribeEvent
    public static void hideEdgeSpeed(GatherSkippedAttributeTooltipsEvent event) {
        if (event.getStack().getItem() instanceof AtomicEdgeItem) event.skipId(Item.BASE_ATTACK_SPEED_ID);
    }

    @SubscribeEvent
    public static void addModuleTooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        var item = stack.getItem();
        if (item instanceof AtomicEdgeItem || item instanceof MekaPistolItem || item instanceof MekaRifleItem || item instanceof MekaSniperItem) {
            if (MekKeyHandler.isKeyPressed(MekanismKeyHandler.detailsKey)) {
                StorageUtils.addStoredEnergy(stack, event.getToolTip(), true);
                ((IModuleContainerItem) item).addModuleDetails(stack, event.getToolTip());
                if (!(item instanceof AtomicEdgeItem) && event.getEntity() != null
                      && event.getEntity().getOffhandItem().is(MekanismItems.PORTABLE_QIO_DASHBOARD)) {
                    event.getToolTip().add(Component.translatable("tooltip.mekanismarmory.field_supply",
                          Minecraft.getInstance().options.keyShift.getTranslatedKeyMessage(),
                          GunInputHandler.RELOAD_KEY.getTranslatedKeyMessage()).withStyle(ChatFormatting.AQUA));
                }
            }
        } else if (stack.is(ArmoryPistolItems.STAR_PULSE)) {
            event.getToolTip().add(WeaponDamageText.pistol(0));
        } else if (item instanceof MultiblockBuilderItem) {
            addDetails(event, "multiblock_builder.anchor", "multiblock_builder.empty");
        } else {
            GunAmmoType ammo = GunAmmoType.forRound(stack);
            if (ammo != null) event.getToolTip().add(WeaponDamageText.rifleRound(ammo.mode()));
        }
    }

    private static void addDetails(ItemTooltipEvent event, String... keys) {
        if (MekKeyHandler.isKeyPressed(MekanismKeyHandler.detailsKey)) {
            addLines(event, keys);
        } else {
            addDetailsHint(event);
        }
    }

    private static void addDetailsHint(ItemTooltipEvent event) {
        event.getToolTip().add(MekanismLang.HOLD_FOR_DETAILS.translateColored(EnumColor.GRAY, EnumColor.INDIGO,
              MekanismKeyHandler.detailsKey.getTranslatedKeyMessage()));
    }

    private static void addLines(ItemTooltipEvent event, String... keys) {
        for (String key : keys) {
            event.getToolTip().add(Component.translatable("tooltip.mekanismarmory." + key).withStyle(ChatFormatting.GRAY));
        }
    }
}
