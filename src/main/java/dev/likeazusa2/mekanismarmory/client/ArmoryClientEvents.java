package dev.likeazusa2.mekanismarmory.client;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.client.gun.GunInputHandler;
import mekanism.api.text.EnumColor;
import mekanism.client.key.MekKeyHandler;
import mekanism.client.key.MekanismKeyHandler;
import mekanism.common.MekanismLang;
import mekanism.common.content.gear.IModuleContainerItem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class ArmoryClientEvents {
    private ArmoryClientEvents() {
    }

    @SubscribeEvent
    public static void addModuleTooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        var item = stack.getItem();
        if (item instanceof MekaRifleItem || item instanceof MekaSniperItem) {
            var options = Minecraft.getInstance().options;
            event.getToolTip().add(Component.translatable(item instanceof MekaSniperItem
                        ? "tooltip.mekanismarmory.sniper_controls" : "tooltip.mekanismarmory.rifle_controls",
                  options.keyAttack.getTranslatedKeyMessage(), options.keyUse.getTranslatedKeyMessage(),
                  GunInputHandler.RELOAD_KEY.getTranslatedKeyMessage()).withStyle(ChatFormatting.GRAY));
            if (item instanceof MekaSniperItem) {
                event.getToolTip().add(Component.translatable("tooltip.mekanismarmory.sniper_loading",
                      GunInputHandler.RELOAD_KEY.getTranslatedKeyMessage()).withStyle(ChatFormatting.GRAY));
            }
        }
        if ((item instanceof AtomicEdgeItem || item instanceof MekaRifleItem || item instanceof MekaSniperItem)
              && item instanceof IModuleContainerItem container) {
            if (MekKeyHandler.isKeyPressed(MekanismKeyHandler.detailsKey)) {
                container.addModuleDetails(stack, event.getToolTip());
            } else {
                event.getToolTip().add(MekanismLang.HOLD_FOR_MODULES.translateColored(EnumColor.GRAY, EnumColor.INDIGO,
                      MekanismKeyHandler.detailsKey.getTranslatedKeyMessage()));
            }
        }
    }
}
