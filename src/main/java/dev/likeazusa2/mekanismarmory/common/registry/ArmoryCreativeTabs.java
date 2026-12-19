package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.function.Supplier;
import mekanism.common.registration.impl.CreativeTabDeferredRegister;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ArmoryCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MekanismArmory.MOD_ID);
    public static final Supplier<CreativeModeTab> MAIN = TABS.register("main", () -> CreativeModeTab.builder()
          .title(Component.translatable("itemGroup.mekanismarmory.main"))
          .icon(ArmoryItems.ATOMIC_EDGE::asStack)
          .displayItems((parameters, output) -> {
              //Existing sword entries, unchanged and in their original order.
              CreativeTabDeferredRegister.addToDisplay(output, (Holder<Item>) ArmoryItems.ATOMIC_EDGE);
              output.accept(ArmoryItems.MODULE_ATOMIC_DISINTEGRATION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_PHASE_BREAKER_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_PHASE_PENETRATION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_TEMPORAL_OVERDRIVE_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_NUCLEAR_DAMAGE_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_CHAIN_FISSION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_ANTIMATTER_EXECUTION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_GRAVITATIONAL_CONFINEMENT_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_QUANTUM_JUDGMENT_UNIT.asStack());
              //Rifle entries, appended after the existing entries: empty and charged rifle, the four units, the rounds, the
              //empty magazines and the empty canisters. No filled canister is offered as a creative default.
              output.accept(ArmoryGunItems.MEKA_RIFLE.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmoryGunItems.MEKA_RIFLE));
              output.accept(ArmoryGunItems.LASER_AMPLIFICATION_UNIT.asStack());
              output.accept(ArmoryGunItems.RADIATION_PROJECTION_UNIT.asStack());
              output.accept(ArmoryGunItems.KINETIC_FIRING_UNIT.asStack());
              output.accept(ArmoryGunItems.CHEMICAL_SPRAYING_UNIT.asStack());
              output.accept(ArmoryGunItems.NORMAL_ROUND.asStack());
              output.accept(ArmoryGunItems.ARMOR_PIERCING_ROUND.asStack());
              output.accept(ArmoryGunItems.EXPLOSIVE_ROUND.asStack());
              output.accept(ArmoryGunItems.NORMAL_MAGAZINE.asStack());
              output.accept(ArmoryGunItems.RADIATION_CANISTER.asStack());
              output.accept(ArmoryGunItems.ACID_CANISTER.asStack());
              output.accept(ArmorySniperItems.MEKA_SNIPER.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmorySniperItems.MEKA_SNIPER));
              output.accept(ArmorySniperItems.ELECTROMAGNETIC_ACCELERATION_UNIT.asStack());
              output.accept(ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack());
              var fullSniperMagazine = ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack();
              SniperState.setRounds(fullSniperMagazine, SniperMagazineItem.CAPACITY);
              output.accept(fullSniperMagazine);
              output.accept(ArmorySniperItems.STARPIERCER_ROUND.asStack());
              output.accept(ArmorySniperItems.NULLPOINT_ROUND.asStack());
              var nullpointMagazine = ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack();
              SniperState.setAmmoType(nullpointMagazine, SniperAmmoType.NULLPOINT);
              SniperState.setRounds(nullpointMagazine, SniperMagazineItem.CAPACITY);
              output.accept(nullpointMagazine);
              output.accept(ArmoryIndustryRegistration.PRECISION_PROCESSOR.asItem());
              output.accept(ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER.asItem());
              ArmoryIndustryItems.MATERIALS.forEach(material -> output.accept(material.asStack()));
              ArmoryMegastructures.PARTS.forEach(part -> output.accept(part.block.asItem()));
              output.accept(ArmoryChemicals.DARK_MATTER_SEED.asStack());
              output.accept(ArmoryItems.MULTIBLOCK_BUILDER.asStack());
              for (var armor : ArmoryOmegaItems.ARMOR) {
                  output.accept(armor.asStack());
                  output.accept(StorageUtils.getFilledEnergyVariant(armor));
              }
              ArmoryOmegaItems.UNITS.forEach(unit -> output.accept(unit.asStack()));
              output.accept(ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.asStack());
              output.accept(ArmoryPistolItems.MEKA_PISTOL.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmoryPistolItems.MEKA_PISTOL));
              output.accept(ArmoryPistolItems.RAPID_ACQUISITION.asStack());
              output.accept(ArmoryPistolItems.WIDE_SCAN.asStack());
              output.accept(ArmoryPistolItems.PULSE_AMPLIFICATION.asStack());
              output.accept(ArmoryPistolItems.STAR_MAGAZINE.asStack());
              var fullStarMagazine = ArmoryPistolItems.STAR_MAGAZINE.asStack();
              PistolState.setRounds(fullStarMagazine, PistolState.CAPACITY);
              output.accept(fullStarMagazine);
              output.accept(ArmoryPistolItems.STAR_PULSE.asStack());
          })
          .build());

    private ArmoryCreativeTabs() {
    }
}
