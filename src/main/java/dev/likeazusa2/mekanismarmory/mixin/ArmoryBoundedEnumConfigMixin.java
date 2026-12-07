package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.List;
import mekanism.api.gear.config.ModuleEnumConfig;
import mekanism.api.text.IHasTextComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Preserves the selectable subset of an Armory bounded enum config across the native {@code with(TYPE)} and {@code with(int)}
 * updates of {@link ModuleEnumConfig}.
 *
 * <p>The pinned Mekanism 10.7.19.85 implementation of both overloads validates the requested value against
 * {@code enumConstants} but then constructs the result through the private {@code (name, value)} constructor. That constructor
 * rebuilds {@code enumConstants} from the full declaring enum, so the first edit widens an Armory bounded config to every enum
 * constant. Native {@code Module.withReplacedConfig} stores that widened result, which would expose higher-tier choices in the
 * Armory GUI and let a later packet select a value that the installed count must not allow.
 *
 * <p>The injection only runs for a config whose name is in the {@link MekanismArmory#MOD_ID} namespace and only when the
 * returned config supports more constants than the original subset. In that case the result is rebuilt with
 * {@link ModuleEnumConfig#createBounded} using the original config name, the already validated selected value and the original
 * subset size. Full native configs, configs of other namespaces, and unchanged values keep the exact native result. The native
 * {@code namedStreamCodec} captures the original list and needs no change.
 */
@Mixin(value = ModuleEnumConfig.class, remap = false)
public abstract class ArmoryBoundedEnumConfigMixin {

    /**
     * The original config's supported constants. The native method is public and its erasure is {@code List}, so the wildcard
     * shadow matches the target {@code List<TYPE>} without reflection or raw field access.
     */
    @Shadow
    public abstract List<?> getEnumConstants();

    /**
     * Limits an Armory config widened by a native value update back to its original selectable subset.
     *
     * @param value selected value, unused; the returned config's value is authoritative
     * @param cir   return callback of the native update
     */
    @Inject(method = "with(Ljava/lang/Enum;)Lmekanism/api/gear/config/ModuleEnumConfig;", at = @At("RETURN"), cancellable = true,
          remap = false)
    private <TYPE extends Enum<TYPE> & IHasTextComponent> void mekanismarmory$preserveBoundsAfterValue(TYPE value,
          CallbackInfoReturnable<ModuleEnumConfig<TYPE>> cir) {
        mekanismarmory$preserveBounds(cir);
    }

    /**
     * Limits an Armory config widened by a native index update back to its original selectable subset.
     *
     * @param index selected enum index, unused; the returned config's value is authoritative
     * @param cir   return callback of the native update
     */
    @Inject(method = "with(I)Lmekanism/api/gear/config/ModuleEnumConfig;", at = @At("RETURN"), cancellable = true, remap = false)
    private <TYPE extends Enum<TYPE> & IHasTextComponent> void mekanismarmory$preserveBoundsAfterIndex(int index,
          CallbackInfoReturnable<ModuleEnumConfig<TYPE>> cir) {
        mekanismarmory$preserveBounds(cir);
    }

    /**
     * Rebuilds only a widened Armory result with the native bounded factory, which does not call either patched overload.
     * Values that the native update rejected never reach {@code RETURN}, and a same-value update returns the original
     * instance, whose size equals the original size, so neither path is altered.
     */
    private <TYPE extends Enum<TYPE> & IHasTextComponent> void mekanismarmory$preserveBounds(
          CallbackInfoReturnable<ModuleEnumConfig<TYPE>> cir) {
        ModuleEnumConfig<TYPE> returned = cir.getReturnValue();
        int originalSize = getEnumConstants().size();
        if (MekanismArmory.MOD_ID.equals(returned.name().getNamespace()) && returned.getEnumConstants().size() > originalSize) {
            //Both native overloads name the result after the receiver, so returned.name() is the original config name here
            cir.setReturnValue(ModuleEnumConfig.createBounded(returned.name(), returned.get(), originalSize));
        }
    }
}
