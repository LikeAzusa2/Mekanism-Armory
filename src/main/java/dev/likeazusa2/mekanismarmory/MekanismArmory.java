package dev.likeazusa2.mekanismarmory;

import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload;
import dev.likeazusa2.mekanismarmory.common.network.OpenSupplyPayload;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryCreativeTabs;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunEntities;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryRifleEffects;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEntities;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.api.MekanismIMC;
import mekanism.common.registries.MekanismModules;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent;

@Mod(MekanismArmory.MOD_ID)
public final class MekanismArmory {
    public static final String MOD_ID = "mekanismarmory";
    private static final String ATOMIC_EDGE_MODULES = MOD_ID + ":atomic_edge_modules";
    private static final String MEKA_PISTOL_MODULES = MOD_ID + ":meka_pistol_modules";
    private static final String MEKA_RIFLE_MODULES = MOD_ID + ":meka_rifle_modules";
    private static final String MEKA_SNIPER_MODULES = MOD_ID + ":meka_sniper_modules";

    public MekanismArmory(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        //Force the module holders, the module item holders and the rifle item holders to initialize before the deferred
        //registers are attached, so the native module item ids (module_*) exist when the module deferred register resolves its
        //item suppliers. ArmoryGunItems declares its items in the existing ArmoryItems.ITEMS register, so that one register is
        //attached exactly once below and carries the sword and the rifle items together.
        dev.likeazusa2.mekanismarmory.common.omega.OmegaConfig.register(container);
        ArmoryGunModules.register();
        ArmoryGunItems.register();
        dev.likeazusa2.mekanismarmory.common.pack.AmmoPack.register();
        ArmorySniperModules.register();
        ArmorySniperItems.register();
        ArmoryPistolItems.register();
        ArmorySniperEntities.register(modBus);
        dev.likeazusa2.mekanismarmory.common.codex.CodexProgress.register(modBus);
        ArmoryIndustryItems.register();
        dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.register();
        dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaItems.register();
        ArmoryIndustryRegistration.register(modBus);
        dev.likeazusa2.mekanismarmory.common.horizon.HorizonBlocks.register(modBus);
        dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.register(modBus);
        dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.register(modBus, container);
        dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks.register(modBus);
        dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage.register(modBus);
        dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures.register(modBus);
        dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation.register(modBus);
        dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis.register(modBus);
        dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary.register(modBus);
        ArmoryItems.ITEMS.register(modBus);
        ArmoryModules.MODULES.register(modBus);
        ArmoryGunData.DATA_COMPONENTS.register(modBus);
        ArmoryGunRecipes.RECIPE_SERIALIZERS.register(modBus);
        ArmoryGunEntities.ENTITIES.register(modBus);
        ArmoryRifleEffects.register(modBus);
        ArmorySounds.register(modBus);
        dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEffects.register(modBus);
        ArmoryCreativeTabs.TABS.register(modBus);
        modBus.addListener(this::enqueueIMC);
        modBus.addListener(IndustryProgramPayload::register);
        modBus.addListener(OpenSupplyPayload::register);
    }

    private void enqueueIMC(InterModEnqueueEvent event) {
        dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorInterop.enqueueIMC(event);
        MekanismIMC.addModuleContainer((Holder<Item>) ArmoryItems.ATOMIC_EDGE, ATOMIC_EDGE_MODULES);
        MekanismIMC.sendModuleIMC(ATOMIC_EDGE_MODULES, MekanismModules.ENERGY_UNIT, MekanismModules.ATTACK_AMPLIFICATION_UNIT,
              ArmoryModules.ATOMIC_DISINTEGRATION_UNIT, ArmoryModules.PHASE_BREAKER_UNIT,
              ArmoryModules.PHASE_PENETRATION_UNIT, ArmoryModules.TEMPORAL_OVERDRIVE_UNIT,
              ArmoryModules.NUCLEAR_DAMAGE_UNIT, ArmoryModules.CHAIN_FISSION_UNIT,
              ArmoryModules.ANTIMATTER_EXECUTION_UNIT, ArmoryModules.GRAVITATIONAL_CONFINEMENT_UNIT,
              ArmoryModules.QUANTUM_JUDGMENT_UNIT);
        //The rifle only accepts the native energy unit and the four rifle units.
        MekanismIMC.addModuleContainer((Holder<Item>) ArmoryGunItems.MEKA_RIFLE, MEKA_RIFLE_MODULES);
        MekanismIMC.sendModuleIMC(MEKA_RIFLE_MODULES, MekanismModules.ENERGY_UNIT,
              ArmoryGunModules.LASER_AMPLIFICATION_UNIT, ArmoryGunModules.RADIATION_PROJECTION_UNIT,
              ArmoryGunModules.KINETIC_FIRING_UNIT, ArmoryGunModules.CHEMICAL_SPRAYING_UNIT);
        MekanismIMC.addModuleContainer((Holder<Item>) ArmorySniperItems.MEKA_SNIPER, MEKA_SNIPER_MODULES);
        MekanismIMC.sendModuleIMC(MEKA_SNIPER_MODULES, MekanismModules.ENERGY_UNIT,
              ArmorySniperModules.ELECTROMAGNETIC_ACCELERATION_UNIT);
        MekanismIMC.addModuleContainer((Holder<Item>) ArmoryPistolItems.MEKA_PISTOL, MEKA_PISTOL_MODULES);
        MekanismIMC.sendModuleIMC(MEKA_PISTOL_MODULES, MekanismModules.ENERGY_UNIT,
              ArmoryPistolModules.RAPID_ACQUISITION, ArmoryPistolModules.WIDE_SCAN, ArmoryPistolModules.PULSE_AMPLIFICATION);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
