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
              // Equipment, with empty and charged variants side by side.
              CreativeTabDeferredRegister.addToDisplay(output, (Holder<Item>) ArmoryItems.ATOMIC_EDGE);
              output.accept(ArmoryGunItems.MEKA_RIFLE.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmoryGunItems.MEKA_RIFLE));
              output.accept(ArmorySniperItems.MEKA_SNIPER.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmorySniperItems.MEKA_SNIPER));
              output.accept(ArmoryPistolItems.MEKA_PISTOL.asStack());
              output.accept(StorageUtils.getFilledEnergyVariant(ArmoryPistolItems.MEKA_PISTOL));
              for (var armor : ArmoryOmegaItems.ARMOR) {
                  output.accept(armor.asStack());
                  output.accept(StorageUtils.getFilledEnergyVariant(armor));
              }

              // Modules in equipment order.
              output.accept(ArmoryItems.MODULE_ATOMIC_DISINTEGRATION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_PHASE_BREAKER_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_PHASE_PENETRATION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_TEMPORAL_OVERDRIVE_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_NUCLEAR_DAMAGE_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_CHAIN_FISSION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_ANTIMATTER_EXECUTION_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_GRAVITATIONAL_CONFINEMENT_UNIT.asStack());
              output.accept(ArmoryItems.MODULE_QUANTUM_JUDGMENT_UNIT.asStack());
              output.accept(ArmoryGunItems.LASER_AMPLIFICATION_UNIT.asStack());
              output.accept(ArmoryGunItems.RADIATION_PROJECTION_UNIT.asStack());
              output.accept(ArmoryGunItems.KINETIC_FIRING_UNIT.asStack());
              output.accept(ArmoryGunItems.CHEMICAL_SPRAYING_UNIT.asStack());
              output.accept(ArmorySniperItems.ELECTROMAGNETIC_ACCELERATION_UNIT.asStack());
              output.accept(ArmoryPistolItems.RAPID_ACQUISITION.asStack());
              output.accept(ArmoryPistolItems.WIDE_SCAN.asStack());
              output.accept(ArmoryPistolItems.PULSE_AMPLIFICATION.asStack());
              ArmoryOmegaItems.UNITS.forEach(unit -> output.accept(unit.asStack()));

              // Rounds, magazines, canisters and ammunition packs.
              output.accept(ArmoryGunItems.NORMAL_ROUND.asStack());
              output.accept(ArmoryGunItems.ARMOR_PIERCING_ROUND.asStack());
              output.accept(ArmoryGunItems.EXPLOSIVE_ROUND.asStack());
              output.accept(ArmorySniperItems.STARPIERCER_ROUND.asStack());
              output.accept(ArmorySniperItems.NULLPOINT_ROUND.asStack());
              output.accept(ArmoryPistolItems.STAR_PULSE.asStack());
              output.accept(ArmoryGunItems.NORMAL_MAGAZINE.asStack());
              output.accept(ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.asStack());
              output.accept(ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack());
              var fullSniperMagazine = ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack();
              SniperState.setRounds(fullSniperMagazine, SniperMagazineItem.CAPACITY);
              output.accept(fullSniperMagazine);
              var nullpointMagazine = ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack();
              SniperState.setAmmoType(nullpointMagazine, SniperAmmoType.NULLPOINT);
              SniperState.setRounds(nullpointMagazine, SniperMagazineItem.CAPACITY);
              output.accept(nullpointMagazine);
              output.accept(ArmoryPistolItems.STAR_MAGAZINE.asStack());
              var fullStarMagazine = ArmoryPistolItems.STAR_MAGAZINE.asStack();
              PistolState.setRounds(fullStarMagazine, PistolState.CAPACITY);
              output.accept(fullStarMagazine);
              output.accept(ArmoryGunItems.RADIATION_CANISTER.asStack());
              output.accept(ArmoryGunItems.ACID_CANISTER.asStack());
              dev.likeazusa2.mekanismarmory.common.pack.AmmoPack.ITEMS.forEach(pack -> output.accept(pack.asStack()));

              // Tools and crafting materials.
              output.accept(ArmoryItems.FIELD_CODEX.asStack());
              output.accept(ArmoryItems.MULTIBLOCK_BUILDER.asStack());
              output.accept(ArmoryIndustryItems.PIPELINE_TUNER.asStack());
              output.accept(ArmoryIndustryItems.WIRELESS_LINKER.asStack());
              ArmoryIndustryItems.MATERIALS.forEach(material -> output.accept(material.asStack()));
              output.accept(ArmoryItems.ALLOY_CARBURIZED.asStack());
              output.accept(ArmoryItems.ALLOY_CONDUCTIVE.asStack());
              output.accept(ArmoryItems.ALLOY_RADIANT.asStack());
              output.accept(ArmoryItems.ALLOY_RESONANT.asStack());
              output.accept(ArmoryItems.ALLOY_PHASE.asStack());
              output.accept(ArmoryItems.ALLOY_SINGULARITY.asStack());
              output.accept(ArmoryItems.RADIANT_CONTROL_CIRCUIT.asStack());
              output.accept(ArmoryItems.RESONANT_CONTROL_CIRCUIT.asStack());
              output.accept(ArmoryItems.PHASE_CONTROL_CIRCUIT.asStack());
              output.accept(ArmoryItems.SINGULARITY_CONTROL_CIRCUIT.asStack());
              output.accept(ArmoryItems.ENRICHED_RADIANCE.asStack());
              output.accept(ArmoryItems.ENRICHED_POLONIUM.asStack());
              output.accept(ArmoryItems.ENRICHED_ANTIMATTER.asStack());
              output.accept(ArmoryItems.ENRICHED_DARK_MATTER.asStack());
              output.accept(ArmoryChemicals.DARK_MATTER_SEED.asStack());

              // Machines and multiblock parts, grouped by structure.
              output.accept(ArmoryIndustryRegistration.INDUSTRIAL_PUMP.asItem());
              output.accept(ArmoryIndustryRegistration.PRECISION_PROCESSOR.asItem());
              output.accept(ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER.asItem());
              ArmoryMegastructures.PARTS.stream().filter(part -> part.role != dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CONTROLLER)
                    .forEach(part -> output.accept(part.block.asItem()));
              dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation.display(output);
              dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis.display(output);
              dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary.display(output);
              dev.likeazusa2.mekanismarmory.common.horizon.HorizonBlocks.display(output);

              // Tiered blocks, grouped by function.
              dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.display(output);
              dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.display(output);
              dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks.display(output);
              dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage.display(output);
          })
          .build());

    private ArmoryCreativeTabs() {
    }
}
