package dev.likeazusa2.mekanismarmory.client.omega;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Bone;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Mesh;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Piece;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaShieldState;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import dev.likeazusa2.mekanismarmory.mixin.client.OmegaAgeableModelAccessor;
import java.util.List;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleHelper;
import mekanism.client.render.armor.ICustomArmor;
import mekanism.common.content.gear.shared.ModuleColorModulationUnit;
import mekanism.common.lib.Color;
import mekanism.common.registries.MekanismModules;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Client armor renderer of one Meka-Omega piece.
 *
 * <p>Implements the native {@link ICustomArmor} contract so the native {@code MekanismArmorLayer} renders the Omega geometry
 * in place of the vanilla armor model, exactly like the native {@code MekaSuitArmor}. Each parsed bone group is attached to
 * the matching {@link HumanoidModel} part with {@code translateAndRotate}, so head/body/arms/legs follow the vanilla pose.
 *
 * <p>The chest animation and the shield indication are independent:
 * <ul>
 *   <li>the two chest containment rings counter-rotate over an 8 second linear loop (outer {@code +360}, inner
 *       {@code -360}) about their own local Z axis while the core sphere stays static;</li>
 *   <li>plate tint and steady emission follow the wearer's synchronized, currently usable shield fill, never a clock.</li>
 * </ul>
 *
 * <p>Empty shields show dark gray plates; full shields restore their authored silver-white. The native color-modulation unit
 * supplies the low-shield tint, which approaches neutral white as the shield fills. Authored dark details and accent textures
 * are preserved. Armor and first-person arms use the same two active shield pools.
 */
public final class OmegaArmorRenderer implements ICustomArmor {

    /** Ring counter-rotation period in ticks (8 seconds). */
    private static final float RING_PERIOD_TICKS = 160.0F;

    private final Piece piece;

    public OmegaArmorRenderer(Piece piece) {
        this.piece = piece;
    }

    public Piece piece() {
        return piece;
    }

    @Override
    public void render(HumanoidModel<? extends LivingEntity> baseModel, PoseStack matrix, MultiBufferSource renderer,
          int light, int overlay, float partialTicks, boolean hasEffect, LivingEntity entity, ItemStack stack) {
        Mesh mesh = OmegaArmorGeometry.mesh(piece);
        if (mesh == null || mesh.isEmpty()) {
            return;
        }
        //Baby players are rendered with a scaled-down model; the native MekaSuit compensates the same way.
        if (baseModel.young) {
            matrix.pushPose();
            try {
                OmegaAgeableModelAccessor scales = (OmegaAgeableModelAccessor) baseModel;
                float inverse = 1.0F / scales.armory$babyBodyScale();
                matrix.scale(inverse, inverse, inverse);
                matrix.translate(0.0D, scales.armory$bodyYOffset() / 16.0D, 0.0D);
                renderBones(mesh, renderer, matrix, baseModel, light, overlay, entity, stack, partialTicks);
            } finally {
                matrix.popPose();
            }
        } else {
            renderBones(mesh, renderer, matrix, baseModel, light, overlay, entity, stack, partialTicks);
        }
    }

    /**
     * Renders one arm in the caller's already fitted first-person pose.
     *
     * <p>The native {@code MekaSuitArmor#renderArm} attaches the arm bone with {@code translateAndRotate} and renders only the
     * arm quads; this method keeps that exact contract so the weapon first-person arms and the native {@code RenderArmEvent}
     * guard can reuse it. The caller owns the pose push/pop and the model pose.
     *
     * @param baseModel the player model whose arm pose must be used
     * @param matrix    current pose stack
     * @param renderer  buffer source
     * @param light     packed light
     * @param overlay   overlay light
     * @param entity    the wearer
     * @param stack     the chest stack
     * @param rightHand whether to draw the right arm
     *
     * @return {@code true} when arm geometry was drawn
     */
    public boolean renderArm(HumanoidModel<? extends LivingEntity> baseModel, PoseStack matrix, MultiBufferSource renderer,
          int light, int overlay, LivingEntity entity, ItemStack stack, boolean rightHand) {
        Mesh mesh = OmegaArmorGeometry.mesh(piece);
        if (mesh == null || mesh.isEmpty()) {
            return false;
        }
        Bone bone = rightHand ? Bone.RIGHT_ARM : Bone.LEFT_ARM;
        List<OmegaArmorGeometry.Quad> quads = mesh.quads(bone);
        if (quads.isEmpty()) {
            return false;
        }
        float shieldFill = shieldFill(entity);
        Color color = color(stack, shieldFill);
        matrix.pushPose();
        try {
            if (rightHand) {
                baseModel.rightArm.translateAndRotate(matrix);
            } else {
                baseModel.leftArm.translateAndRotate(matrix);
            }
            VertexConsumer base = renderer.getBuffer(RenderType.entityCutoutNoCull(piece.texture()));
            OmegaArmorGeometry.emit(base, matrix.last(), quads, light, overlay, color.rf(), color.gf(), color.bf(), color.af());
            emitEmissive(renderer, matrix, quads, overlay, shieldFill);
        } finally {
            matrix.popPose();
        }
        return true;
    }

    private void renderBones(Mesh mesh, MultiBufferSource renderer, PoseStack matrix,
          HumanoidModel<? extends LivingEntity> baseModel, int light, int overlay, LivingEntity entity, ItemStack stack,
          float partialTicks) {
        float shieldFill = shieldFill(entity);
        Color color = color(stack, shieldFill);
        float worldTime = time(entity, partialTicks);
        for (Bone bone : Bone.values()) {
            List<OmegaArmorGeometry.Quad> quads = mesh.quads(bone);
            if (quads.isEmpty()) {
                continue;
            }
            matrix.pushPose();
            try {
                //Attach to the matching vanilla part, exactly like the native ModelPos.translate.
                translateBone(bone, baseModel, matrix);
                //Rings counter-rotate about their own local Z axis over 8 seconds; the core sphere stays static.
                if (bone == Bone.CORE_OUTER_RING || bone == Bone.CORE_INNER_RING) {
                    Vector3f center = mesh.ringCenter(bone);
                    if (center != null) {
                        float degrees = 360.0F * (worldTime / RING_PERIOD_TICKS);
                        if (bone == Bone.CORE_INNER_RING) {
                            degrees = -degrees;
                        }
                        matrix.translate(center.x, center.y, center.z);
                        matrix.mulPose(new Quaternionf(new AxisAngle4f((float) Math.toRadians(degrees), 0.0F, 0.0F, 1.0F)));
                        matrix.translate(-center.x, -center.y, -center.z);
                    }
                }
                VertexConsumer base = renderer.getBuffer(RenderType.entityCutoutNoCull(piece.texture()));
                OmegaArmorGeometry.emit(base, matrix.last(), quads, light, overlay, color.rf(), color.gf(), color.bf(), color.af());
                emitEmissive(renderer, matrix, quads, overlay, shieldFill);
            } finally {
                matrix.popPose();
            }
        }
    }

    private void emitEmissive(MultiBufferSource renderer, PoseStack matrix, List<OmegaArmorGeometry.Quad> quads, int overlay,
          float shieldFill) {
        //Steady shield indication: a constant shield balance must never pulse with world time.
        float alpha = 0.35F + 0.65F * shieldFill;
        VertexConsumer emissive = renderer.getBuffer(RenderType.entityTranslucentEmissive(piece.emissive()));
        OmegaArmorGeometry.emit(emissive, matrix.last(), quads, LightTexture.FULL_BRIGHT, overlay, 1.0F, 1.0F, 1.0F, alpha);
    }

    private static void translateBone(Bone bone, HumanoidModel<? extends LivingEntity> baseModel, PoseStack matrix) {
        switch (bone) {
            case HEAD -> baseModel.head.translateAndRotate(matrix);
            case BODY, CORE_OUTER_RING, CORE_INNER_RING -> baseModel.body.translateAndRotate(matrix);
            case RIGHT_ARM -> baseModel.rightArm.translateAndRotate(matrix);
            case LEFT_ARM -> baseModel.leftArm.translateAndRotate(matrix);
            case RIGHT_LEG -> baseModel.rightLeg.translateAndRotate(matrix);
            case LEFT_LEG -> baseModel.leftLeg.translateAndRotate(matrix);
        }
    }

    /** {@return the shared client animation clock in ticks (world time + partial tick), or 0 outside a level}. */
    private static float time(LivingEntity entity, float partialTicks) {
        return entity == null || entity.level() == null ? 0.0F : entity.level().getGameTime() + partialTicks;
    }

    /** {@return the combined fill of active pools, excluding suspended balances and clipping each pool independently}. */
    private static float shieldFill(LivingEntity entity) {
        double moduleCapacity = OmegaDefense.moduleCapacity(entity);
        double coreCapacity = OmegaDefense.coreCapacity(entity);
        double capacity = moduleCapacity + coreCapacity;
        if (capacity <= 0.0D) {
            return 0.0F;
        }
        OmegaShieldState state = OmegaDefense.shieldState(entity).clampedTo(moduleCapacity, coreCapacity);
        return (float) ((state.module() + state.core()) / capacity);
    }

    /** {@return the shield-controlled tint, with the native color unit supplying the low-shield hue}. */
    private static Color color(ItemStack stack, float shieldFill) {
        IModule<ModuleColorModulationUnit> colorUnit = IModuleHelper.INSTANCE.getModule(stack, MekanismModules.COLOR_MODULATION_UNIT);
        Color tint = colorUnit != null ? colorUnit.getCustomInstance().color() : Color.WHITE;
        double brightness = 0.45D + 0.55D * shieldFill;
        return Color.rgbad(brightness * (tint.rd() + (1.0D - tint.rd()) * shieldFill),
              brightness * (tint.gd() + (1.0D - tint.gd()) * shieldFill),
              brightness * (tint.bd() + (1.0D - tint.bd()) * shieldFill), tint.ad());
    }
}
