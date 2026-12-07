package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaHealthSlot;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaIntegrity;
import java.lang.ref.WeakReference;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Lowest supported health setter and bounded reconciliation of raw DataItem.value edits. */
@Mixin(value = SynchedEntityData.DataItem.class, remap = false)
public abstract class OmegaHealthDataItemMixin<T> implements OmegaHealthSlot {
    @Shadow T value;
    @Shadow private boolean dirty;
    @Unique private WeakReference<LivingEntity> armory$healthOwner;

    @Override public void armory$bindHealthOwner(LivingEntity owner) {
        armory$healthOwner = new WeakReference<>(owner);
    }

    @WrapMethod(method = "setValue(Ljava/lang/Object;)V")
    private void armory$pricedHealthWrite(T requested, Operation<Void> original) {
        LivingEntity owner = armory$healthOwner == null ? null : armory$healthOwner.get();
        if (requested instanceof Float health && OmegaIntegrity.relevant(owner)) {
            var decision = OmegaDefense.handleHealthWrite(owner, health);
            if (decision.prevented()) return;
            @SuppressWarnings("unchecked") T replacement = (T) Float.valueOf(decision.requested());
            original.call(replacement);
            OmegaIntegrity.acceptHealth(owner, decision.requested());
        } else original.call(requested);
    }

    @WrapMethod(method = "getValue()Ljava/lang/Object;")
    private T armory$validateRawHealth(Operation<T> original) {
        T result = original.call();
        LivingEntity owner = armory$healthOwner == null ? null : armory$healthOwner.get();
        if (result instanceof Float health && OmegaIntegrity.relevant(owner)) {
            float checked = OmegaIntegrity.observeHealth(owner, health);
            if (Float.floatToIntBits(checked) != Float.floatToIntBits(health)) {
                @SuppressWarnings("unchecked") T replacement = (T) Float.valueOf(checked);
                value = replacement;
                dirty = true;
                ((OmegaSynchedDataAccessor) owner.getEntityData()).armory$dirty(true);
                return replacement;
            }
        }
        return result;
    }
}
