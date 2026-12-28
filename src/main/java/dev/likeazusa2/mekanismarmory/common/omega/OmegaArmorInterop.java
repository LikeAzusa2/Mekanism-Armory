package dev.likeazusa2.mekanismarmory.common.omega;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import mekanism.api.MekanismIMC;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.gear.ModuleData;
import mekanism.common.config.MekanismConfig;
import mekanism.common.registries.MekanismItems;
import mekanism.common.registries.MekanismModules;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import org.jetbrains.annotations.Nullable;

/** Native slot-equivalent module support, including third-party additions to the original armor. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class OmegaArmorInterop {
    private OmegaArmorInterop() {
    }

    public static void enqueueIMC(InterModEnqueueEvent event) {
        for (var holder : ArmoryOmegaItems.ARMOR) {
            OmegaArmorItem armor = holder.get();
            String method = MekanismArmory.MOD_ID + ":omega_" + armor.getType().getName() + "_modules";
            MekanismIMC.addModuleContainer((Holder<Item>) holder, method);
            for (var module : ArmoryOmegaModules.forSlot(armor.getType().getSlot())) {
                MekanismIMC.sendModuleIMC(method, module);
            }
        }
    }

    @Nullable
    public static Item vanillaEquivalent(Item item) {
        if (!(item instanceof OmegaArmorItem armor)) {
            return null;
        }
        return switch (armor.getType()) {
            case HELMET -> MekanismItems.MEKASUIT_HELMET.get();
            case CHESTPLATE -> MekanismItems.MEKASUIT_BODYARMOR.get();
            case LEGGINGS -> MekanismItems.MEKASUIT_PANTS.get();
            case BOOTS -> MekanismItems.MEKASUIT_BOOTS.get();
            default -> null;
        };
    }

    public static boolean hasGravityControl(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty() || !MekanismConfig.gear.isLoaded()) return false;
        var gravity = IModuleHelper.INSTANCE.getIfEnabled(stack, MekanismModules.GRAVITATIONAL_MODULATING_UNIT);
        return gravity != null && gravity.hasEnoughEnergy(stack, MekanismConfig.gear.mekaSuitEnergyUsageGravitationalModulation);
    }

    @SubscribeEvent
    public static void gravityAttribute(ItemAttributeModifierEvent event) {
        var stack = event.getItemStack();
        if (!(stack.getItem() instanceof OmegaArmorItem armor) || armor.getType().getSlot() != net.minecraft.world.entity.EquipmentSlot.CHEST) {
            return;
        }
        if (hasGravityControl(stack)) {
            event.addModifier(NeoForgeMod.CREATIVE_FLIGHT, new AttributeModifier(MekanismArmory.id("omega_gravity"),
                  1, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.CHEST);
        }
    }
}
