package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.client.gun.GunRenderContext;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Six approved OBJ meshes; all motion comes from the formally converted source clips. */
public final class SniperRenderer extends BlockEntityWithoutLevelRenderer {
    private static SniperRenderer instance;
    private static final Set<String> MISSING = new HashSet<>();

    private SniperRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }
    public static SniperRenderer get() { if (instance == null) instance = new SniperRenderer(); return instance; }
    static void resetMissingReports() { MISSING.clear(); }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        boolean held = context.firstPerson() || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
              || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
        UUID shooter = context.firstPerson() ? (mc.player == null ? null : mc.player.getUUID())
              : held ? GunRenderContext.currentPlayer() : null;
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        SniperAnimation.Frame frame = held ? SniperRenderContext.current() : null;
        if (frame == null) frame = SniperAnimation.sample(shooter, stack, partial, context.firstPerson());
        pose.pushPose();
        try {
            if (!held) {
                // Centre the actual construction bounds for GUI, dropped items, item frames, and head/none contexts.
                pose.translate(0, -0.0390625F, 0.40296875F);
            }
            for (String part : SniperAnimation.PARTS) {
                if (!frame.visible(part)) continue;
                BakedModel model = SniperModels.part(part);
                if (model == null) {
                    if (MISSING.add(part)) LogUtils.getLogger().error("Missing Meka sniper part model {}", SniperModels.location(part));
                    model = mc.getModelManager().getMissingModel();
                }
                boolean emissive = part.equals("charge_fill") || part.equals("charge_ready");
                pose.pushPose();
                try {
                    pose.mulPose(frame.partTransform(part));
                    // No-cull preserves left-main-arm reflection; MTL Ka limits breathing emission to authored accents.
                    var consumer = buffers.getBuffer(emissive ? RenderType.entityTranslucentEmissive(TextureAtlas.LOCATION_BLOCKS)
                          : RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
                    mc.getItemRenderer().renderModelLists(model, stack, emissive ? LightTexture.FULL_BRIGHT : light, overlay, pose, consumer);
                    if (held && part.equals("fixed")) {
                        dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects.render(shooter,
                              dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle.Kind.SNIPER, context, pose, buffers);
                    }
                } finally { pose.popPose(); }
            }
            var state = shooter == null ? null : SniperClientState.serverStateFor(shooter, stack);
            if (state != null && (state.phase() == dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase.RELOAD_LOOSE
                  || state.phase() == dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase.RELOAD_FILL_SWAP)
                  && SniperClientState.reloading(SniperClientState.phaseFor(shooter, stack, partial))) {
                float round = dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline.roundProgress(
                      SniperClientState.phaseElapsedTicksFor(shooter, stack, partial), state.plannedRounds(), 24, 8);
                if (round >= 0) {
                    pose.pushPose();
                    try {
                        pose.mulPose(frame.partTransform("magazine"));
                        pose.translate(.5, .52 + .2 * (1 - round), .2059375);
                        // Lay the upright item along the magazine, with its tip pointing forward (-Z).
                        pose.mulPose(Axis.XP.rotationDegrees(-90));
                        pose.scale(.30F, .30F, .30F);
                        mc.getItemRenderer().renderStatic(new ItemStack(state.ammoType().getRoundItem()), ItemDisplayContext.FIXED,
                              light, overlay, pose, buffers, mc.level, 0);
                    } finally { pose.popPose(); }
                }
            }
        } finally { pose.popPose(); }
    }
}
