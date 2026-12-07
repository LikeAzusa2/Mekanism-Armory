package dev.likeazusa2.mekanismarmory.mixin;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.module.ArmoryConfigCompatibility;
import java.util.List;
import java.util.Set;
import mekanism.api.MekanismAPI;
import mekanism.api.gear.ModuleData;
import mekanism.api.gear.config.ModuleConfig;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Gives the nine exact Armory units a saved data decoder that can read the config lists written before the universal output
 * power config was removed.
 *
 * <p>The native {@link ModuleData#configCodecs(int)} returns the positional module config list codec used by item saved data.
 * The eight established units used to save an {@code effect_multiplier} entry directly after the enabled switch, and the
 * Quantum Judgment Unit used to save a removed ability entry in the same position. This injection replaces the returned codec
 * only on the exact registered Armory module ids with {@link ArmoryConfigCompatibility#forArmorySaves}; that wrapper leaves
 * encoding untouched, removes only the exact obsolete name, preserves every retained specific selection verbatim, fills
 * missing configs with the native defaults of the installed count, migrates exact retired temporal and kinetic enum values,
 * and then lets the native decoder run.
 *
 * <p>The receiver is identified through its registry id at execution time, so native modules and every other module keep the
 * exact native codec instance. {@code configStreamCodecs(int)} is not touched, so network encoding is unchanged.
 */
@Mixin(value = ModuleData.class, remap = false)
public abstract class QuantumConfigCodecMixin {

    /**
     * Replaces the saved data codec of the exact Armory units only.
     *
     * @param installed number of installed units whose codec was requested
     * @param cir       native return value of {@code configCodecs(int)}
     */
    @Inject(method = "configCodecs", at = @At("RETURN"), cancellable = true, remap = false)
    private void mekanismarmory$readLegacyArmoryConfigs(int installed,
          CallbackInfoReturnable<Codec<List<ModuleConfig<?>>>> cir) {
        ModuleData<?> moduleData = (ModuleData<?>) (Object) this;
        ResourceLocation id = MekanismAPI.MODULE_REGISTRY.getKey(moduleData);
        Set<ResourceLocation> obsoleteNames = ArmoryConfigCompatibility.obsoleteNames(id);
        if (obsoleteNames != null) {
            cir.setReturnValue(ArmoryConfigCompatibility.forArmorySaves(cir.getReturnValue(),
                  moduleData.defaultConfigs(installed), obsoleteNames,
                  ArmoryConfigCompatibility.migratesTemporalAttackSpeed(id),
                  ArmoryConfigCompatibility.migratesKineticShotInterval(id), installed));
        }
    }
}
