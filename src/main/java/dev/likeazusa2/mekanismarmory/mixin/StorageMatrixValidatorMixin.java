package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.StorageComponents;
import mekanism.common.content.matrix.MatrixValidator;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = MatrixValidator.class, remap = false)
abstract class StorageMatrixValidatorMixin {
    @ModifyExpressionValue(method = "validateInner", at = @At(value = "INVOKE",
          target = "Lmekanism/common/content/blocktype/BlockType;is(Lnet/minecraft/world/level/block/Block;[Lmekanism/common/content/blocktype/BlockType;)Z"))
    private boolean armory$allowMatrixPart(boolean original, BlockState state) {
        return original || state.getBlock().asItem() instanceof StorageComponents.MatrixItem;
    }
}
