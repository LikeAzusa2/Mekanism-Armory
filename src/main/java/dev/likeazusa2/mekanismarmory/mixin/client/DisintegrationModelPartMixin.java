package dev.likeazusa2.mekanismarmory.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationCapture;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records hierarchy only while the dissolution CPU sink owns capture. Native and quantum draws are unchanged. */
@Mixin(ModelPart.class)
abstract class DisintegrationModelPartMixin {
    @Shadow @Final private Map<String, ModelPart> children;

    @Inject(method = "getChild(Ljava/lang/String;)Lnet/minecraft/client/model/geom/ModelPart;", at = @At("RETURN"))
    private void mekanismarmory$namePart(String name, CallbackInfoReturnable<ModelPart> result) {
        DisintegrationCapture.name(result.getReturnValue(), name);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V", at = @At("HEAD"))
    private void mekanismarmory$enterPart(PoseStack pose, VertexConsumer consumer, int light, int overlay,
                                          int color, CallbackInfo callback) {
        DisintegrationCapture.enter((ModelPart)(Object)this, children, pose);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V", at = @At("RETURN"))
    private void mekanismarmory$exitPart(PoseStack pose, VertexConsumer consumer, int light, int overlay,
                                         int color, CallbackInfo callback) {
        DisintegrationCapture.exit();
    }
}
