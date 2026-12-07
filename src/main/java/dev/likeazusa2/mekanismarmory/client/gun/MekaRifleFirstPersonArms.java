package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponClientDispatch;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponArmArmor;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.mixin.client.MekaRifleItemInHandAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * First-person native player arms of the main-hand Meka-Rifle at rest, while aiming and during reloads.
 *
 * <h2>The native hand pass, not a world stage</h2>
 * The hook is the native {@link RenderHandEvent}. NeoForge fires it from
 * {@code ItemInHandRenderer.renderHandsWithItems} inside {@code GameRenderer.renderItemInHand}, i.e. in the real first-person
 * hand pass with the real hand pose stack (eye frame plus the shared view-bob rotation). Cancelling the event is the native
 * mechanism that skips the vanilla {@code renderArmWithItem} for that hand, so nothing is drawn twice.
 *
 * <p>An earlier revision cancelled both hands and then tried to draw the arms at
 * {@link net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage#AFTER_ENTITIES}. That stage runs inside
 * {@code LevelRenderer.renderLevel}, which {@code GameRenderer} calls <em>before</em> {@code renderItemInHand} (pinned
 * {@code GameRenderer.java:1271-1277}), so it is a different pass with a different matrix, and the cancelled rifle was never
 * re-drawn. This class now does everything inside the hand event: it re-draws the rifle once with the exact native
 * {@link ItemRenderer#renderStatic} call and the existing extension pose, then draws both real native arms in that same hand
 * frame. No world-stage queue and no stored event reference survive a frame.
 *
 * <h2>Continuous two-handed hold</h2>
 * The replacement runs whenever the local player's main hand holds a rifle. A server-confirmed reload sample moves the
 * support hand continuously from the foregrip to the attachment and back. Outside a reload a nonempty off hand keeps its
 * native item rendering and replaces the custom support arm. An empty off hand uses the two-handed rifle hold.
 *
 * <h2>Real arms, real skin, real model</h2>
 * Both arms are the exact local player's native {@link PlayerModel} arm and sleeve parts, rendered with that player's
 * {@code getSkin().texture()}, the default/slim geometry of that player's own {@link PlayerRenderer}, and the sleeve visibility
 * the player enabled ({@code Player#isModelPartShown}). The parts are drawn directly (not through
 * {@link PlayerRenderer#renderRightHand}/{@link PlayerRenderer#renderLeftHand}) because {@code PlayerRenderer.renderHand} runs
 * {@code setupAnim}, which for a held rifle applies the custom two-handed {@link MekaRifleArmPose} hold to <em>both</em>
 * arms, and then resets only {@code xRot}. The leftover {@code yRot}/{@code zRot} of that rifle pose would corrupt a
 * first-person arm, so each part is reset to its baked neutral pose and its position zeroed, and the pose stack carries the
 * whole arm orientation.
 *
 * <h2>Arm orientation: +Y from an offscreen shoulder toward the wrist</h2>
 * A native arm box extends along its own local {@code +Y} axis from the shoulder (the part pivot) to the fist. To put the fist
 * exactly on an anchor, the arm is oriented by a quaternion that rotates the local {@code +Y} onto the unit direction from an
 * offscreen shoulder toward the wrist, and the arm is translated so its fist tip lands on the anchor. The rotation is the
 * shortest-arc {@link Quaternionf#rotationTo(Vector3f, Vector3f)}, which is deterministic and carries no roll ambiguity, so the
 * arm does not spin as the anchor moves along the reload. The shoulder direction is a fixed lower trigger-side point, so the arm
 * always reads as coming up from below the screen toward the grip / attachment, never from a repeated large vanilla arm
 * translation. The fist tip is the neutral box's own bottom-centre, so the contact is exact rather than eyeballed.
 *
 * <h2>Anchors from the exact pose, not guessed constants</h2>
 * The trigger (grip) hand and the support hand are placed at points derived from the <em>exact</em> pose the native item
 * renderer uses: a copy of the grip-frame pose is multiplied by the real baked first-person display transform (the same
 * {@code BakedModel.applyTransform} the native renderer calls), giving the authoring-model-space to view-space matrix. The grip
 * (authoring origin) and the support anchor (plus the blended reload displacement) are transformed through it, so the arms are
 * registered against the rifle the renderer actually draws instead of an unrelated fixed depth/offset.
 *
 * <h2>Which arm does what</h2>
 * The trigger arm is the main arm (the main hand holds the rifle) and stays on the grip throughout the hold and reload.
 * The opposite support arm follows {@link #supportPoint}: on the foregrip normally and on the current magazine / radiation /
 * acid attachment at the furthest point of the reload.
 *
 * <h2>Authority</h2>
 * The reload is never predicted. {@link MekaRifleReloadTrajectory} samples {@link GunClientState} for the local player's UUID,
 * which is fed only by server-confirmed reload payloads and interpolated from their receipt time; when the reload ends or is
 * cancelled the sample becomes {@code null} and the support hand returns to the foregrip in that same frame.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class MekaRifleFirstPersonArms {

    /**
     * Distance from the arm part's pivot (the shoulder) to the fist tip along the arm's own {@code +Y}, in blocks. The native
     * arm box is {@code addBox(..., 12, ...)} tall with the shoulder cap 2 units above the pivot, so the fist bottom sits 10
     * authoring units (10/16 block) below the pivot. This is the same for the default and slim geometries.
     */
    private static final float ARM_TIP_Y = 10F / 16F;
    /** View-space X of the fixed offscreen shoulder, on the trigger side, in blocks. */
    private static final float SHOULDER_X = 0.76F;
    /** View-space Y of the fixed offscreen shoulder: below the screen, so the arm rises into view. */
    private static final float SHOULDER_Y = -0.85F;
    /** View-space Z of the fixed offscreen shoulder: slightly behind the eye, so the arm comes from the player's own body. */
    private static final float SHOULDER_Z = 0.10F;

    private MekaRifleFirstPersonArms() {
    }

    // ------------------------------------------------------------------ native hand event

    /**
     * Handles the first-person hand pass of a player whose main hand holds a rifle.
     *
     * <p>The main-hand event is cancelled and replaced: the rifle is drawn exactly once with the native item renderer and the
     * existing extension pose, then the visible native arms are drawn in the same hand frame. A nonempty off hand outside a
     * reload is left to the native item path, and its custom support arm is omitted to avoid drawing that arm twice.
     *
     * @param event native hand event
     */
    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        WeaponClientDispatch.renderHand(event);
    }

    public static void renderRifleHand(RenderHandEvent event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        ItemStack mainStack = player.getMainHandItem();
        if (!(mainStack.getItem() instanceof MekaRifleItem)) {
            //Only the main-hand rifle is handled; a rifle in the off hand is left to the vanilla path.
            return;
        }
        //Ownership follows the server flag, not the interpolated trajectory's open (0, 1) interval.
        //At either endpoint the sample is null, but this hand still belongs to the confirmed reload.
        boolean reloading = GunClientState.isReloadingFor(player.getUUID());
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (!reloading && !event.getItemStack().isEmpty()) {
                return;
            }
            //The support arm drawn below is this off arm; suppress the vanilla off hand so it is not drawn twice.
            event.setCanceled(true);
            return;
        }
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        event.setCanceled(true);
        MekaRifleReloadTrajectory.Sample reload = MekaRifleReloadTrajectory.sample(player.getUUID(), mainStack);
        renderReloadedRifleAndArms(event, player, mainStack, reload, reloading);
    }

    // ------------------------------------------------------------------ rendering

    /**
     * Draws the main-hand rifle exactly once and the eligible native arms in the cancelled main-hand event's frame.
     *
     * @param event  cancelled main-hand event, the source of the pose stack, buffers, light and swing/equip progress
     * @param player the local player, whose skin, model and sleeve settings are used
     * @param stack  the main-hand rifle stack
     * @param reload the shared reload sample driving the support arm, or {@code null} for the foregrip hold
     * @param reloading the authoritative reload flag, including the trajectory endpoints
     */
    private static void renderReloadedRifleAndArms(RenderHandEvent event, LocalPlayer player, ItemStack stack,
                                                   MekaRifleReloadTrajectory.Sample reload, boolean reloading) {
        PlayerRenderer renderer = playerRenderer(player);
        if (renderer == null) {
            return;
        }
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        float partialTick = event.getPartialTick();
        float equipProgress = event.getEquipProgress();
        float swingProgress = event.getSwingProgress();

        HumanoidArm triggerArm = player.getMainArm();
        boolean leftHand = triggerArm == HumanoidArm.LEFT;
        ItemDisplayContext context = leftHand
              ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND
              : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
        int seed = player.getId() + context.ordinal();
        ItemRenderer itemRenderer = Minecraft.getInstance().getItemRenderer();

        //Both anchors are authoring-model-space points (grip at the origin, one authoring unit is 1/16 block), the same space
        //the baked rifle parts are drawn in. The trigger (grip) hand is the rifle's authoring origin. The support hand is the
        //shared support anchor plus the reload displacement, which by construction equals the current attachment's seat plus
        //its reload offset, i.e. the exact position the attachment part is drawn at. Handedness is not applied here: the
        //native display transform (resolved per hand below) already mirrors the rifle for a left trigger arm, so feeding the
        //unmirrored authoring point through the exact pose mirrors it exactly once.
        Vector3f gripModel = new Vector3f(0F, -2.5F / 16F, 0F);
        Vector3f supportModel = supportPoint(reload);
        if (reload != null && reload.slot() == GunState.MAGAZINE) {
            supportModel.x += (leftHand ? 1F : -1F) * (1.4F / 16F) * reload.amount();
        }

        Vector3f gripView;
        Vector3f supportView;
        Matrix4f eyeToHandFrame = new Matrix4f(pose.last().pose()).invert();
        //1. Draw the rifle exactly once, with the exact native render call and the existing extension pose, and capture the
        //   exact post-display matrix on a copy of the grip-frame pose so the arm anchors are derived from the real rifle.
        pose.pushPose();
        try {
            MekaRifleClientExtensions.get()
                  .applyForgeHandTransform(pose, player, triggerArm, stack, partialTick, equipProgress, swingProgress);
            Matrix4f modelToView = eyeToHandFrame.mul(exactModelToView(pose, itemRenderer, stack, player, context, leftHand, seed));
            gripView = modelToView.transformPosition(new Vector3f(gripModel));
            supportView = modelToView.transformPosition(new Vector3f(supportModel));
            itemRenderer.renderStatic(player, stack, context, leftHand, pose, buffers, player.level(), light,
                  OverlayTexture.NO_OVERLAY, seed);
        } finally {
            pose.popPose();
        }

        //2. Match vanilla invisibility: held items remain visible, but native skin and sleeves do not.
        if (player.isInvisible()) {
            return;
        }
        PlayerModel<AbstractClientPlayer> model = renderer.getModel();
        renderNativeArm(pose, buffers, light, player, model, triggerArm, gripView);
        //MAIN_HAND runs before OFF_HAND. Match the same native cached stack that its later event receives,
        //including the old item while vanilla lowers it after an inventory change.
        ItemStack renderedOffhand = ((MekaRifleItemInHandAccessor) Minecraft.getInstance()
              .getEntityRenderDispatcher().getItemInHandRenderer()).armory$getRenderedOffhandItem();
        if (reloading || renderedOffhand.isEmpty()) {
            renderNativeArm(pose, buffers, light, player, model, triggerArm.getOpposite(), supportView);
        }
    }

    /** Shared, continuous hand target: foregrip at rest, attachment at full removal. */
    static Vector3f supportPoint(@Nullable MekaRifleReloadTrajectory.Sample reload) {
        Vector3f point = MekaRifleHoldGeometry.supportAnchor();
        if (reload != null) {
            point.fma(reload.amount(), reload.hand());
        }
        return point;
    }

    /**
     * {@return the exact authoring-model-space to view-space matrix the native item renderer will use for this context}.
     *
     * <p>A copy of the current grip-frame pose is multiplied by the very display transform the native renderer applies
     * ({@code BakedModel.applyTransform}, resolved from the same model/seed the render call uses). The native renderer then
     * applies the same transform and the {@code -[0.5,0.5,0.5]} shift, and the baked part geometry carries the matching
     * {@code +[0.5,0.5,0.5]}, so a point at authoring units {@code p} (grip at the origin) maps to view space as
     * {@code (gripFrame * display) * p}. Nothing here is re-derived from authored numbers.
     */
    private static Matrix4f exactModelToView(PoseStack gripFrame, ItemRenderer itemRenderer, ItemStack stack,
                                             LocalPlayer player, ItemDisplayContext context, boolean leftHand, int seed) {
        PoseStack display = new PoseStack();
        display.last().pose().set(gripFrame.last().pose());
        BakedModel model = itemRenderer.getModel(stack, player.level(), player, seed);
        model.applyTransform(context, display, leftHand);
        return new Matrix4f(display.last().pose());
    }

    /**
     * Draws one real native player arm (arm part plus sleeve) so its fist sits exactly on the given view-space anchor.
     *
     * <p>The arm box extends along its own local {@code +Y} from the shoulder (the part pivot) to the fist. The part is reset to
     * its baked neutral pose and its position zeroed, so the part origin is the shoulder and local {@code +Y} is the
     * shoulder-to-fist axis. The arm is then oriented by the shortest-arc quaternion that rotates local {@code +Y} onto the unit
     * direction from a fixed offscreen shoulder toward the anchor, and translated so the fist tip (the neutral box's own
     * bottom-centre, {@value #ARM_TIP_Y} blocks out along {@code +Y}) lands on the anchor. That makes the contact exact and the
     * roll stable as the anchor travels the reload, with no repeated large vanilla arm translation. The part pose and visibility
     * are saved before and restored after, so this draw never corrupts the model for any other pass.
     *
     * @param pose     hand-frame pose stack
     * @param buffers  render buffers of the cancelled hand
     * @param light    packed light of the cancelled hand
     * @param player   the local player, whose skin and sleeve settings are used
     * @param model    the player's own model
     * @param arm      the arm to draw
     * @param handView view-space point the fist should reach
     */
    private static void renderNativeArm(PoseStack pose, MultiBufferSource buffers, int light, LocalPlayer player,
                                        PlayerModel<AbstractClientPlayer> model, HumanoidArm arm, Vector3f handView) {
        boolean right = arm == HumanoidArm.RIGHT;
        ModelPart armPart = right ? model.rightArm : model.leftArm;
        ModelPart sleevePart = right ? model.rightSleeve : model.leftSleeve;

        //Save the exact pose and visibility so this draw leaves the shared player model untouched for every other pass.
        PartPose armSaved = armPart.storePose();
        PartPose sleeveSaved = sleevePart.storePose();
        Vector3f armScale = new Vector3f(armPart.xScale, armPart.yScale, armPart.zScale);
        Vector3f sleeveScale = new Vector3f(sleevePart.xScale, sleevePart.yScale, sleevePart.zScale);
        boolean armWasVisible = armPart.visible;
        boolean sleeveWasVisible = sleevePart.visible;
        try {
            //Neutral baked pose with the position zeroed: the part origin becomes the shoulder and local +Y is shoulder->fist.
            armPart.resetPose();
            sleevePart.resetPose();
            armPart.setPos(0F, 0F, 0F);
            sleevePart.setPos(0F, 0F, 0F);
            armPart.xScale = armPart.yScale = armPart.zScale = 1;
            sleevePart.xScale = sleevePart.yScale = sleevePart.zScale = 1;
            armPart.visible = true;
            sleevePart.visible = player.isModelPartShown(right ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE);

            //Direction from a fixed offscreen shoulder (below the screen, on the trigger side, slightly behind the eye) toward
            //the anchor. The arm is then placed so its fist tip lands exactly on the anchor along that direction.
            float side = right ? 1F : -1F;
            Vector3f shoulder = new Vector3f(side * SHOULDER_X, SHOULDER_Y, SHOULDER_Z);
            Vector3f dir = new Vector3f(handView).sub(shoulder);
            if (dir.lengthSquared() < 1.0E-6F) {
                dir.set(0F, 1F, 0F);
            }
            dir.normalize();
            //Shortest-arc rotation of local +Y onto dir: deterministic and roll-stable.
            Quaternionf orient = new Quaternionf().rotationTo(new Vector3f(0F, 1F, 0F), dir);
            //Shoulder so that origin + ARM_TIP_Y*dir == anchor.
            Vector3f shoulderPos = new Vector3f(handView).fma(-ARM_TIP_Y, dir);

            pose.pushPose();
            try {
                pose.translate(shoulderPos.x, shoulderPos.y, shoulderPos.z);
                pose.mulPose(orient);
                if (!WeaponArmArmor.render(pose, buffers, light, player, model, arm)) {
                    ResourceLocation texture = player.getSkin().texture();
                    armPart.render(pose, buffers.getBuffer(RenderType.entitySolid(texture)),
                          light, OverlayTexture.NO_OVERLAY);
                    sleevePart.render(pose, buffers.getBuffer(RenderType.entityTranslucent(texture)),
                          light, OverlayTexture.NO_OVERLAY);
                }
            } finally {
                pose.popPose();
            }
        } finally {
            armPart.loadPose(armSaved);
            sleevePart.loadPose(sleeveSaved);
            armPart.xScale = armScale.x; armPart.yScale = armScale.y; armPart.zScale = armScale.z;
            sleevePart.xScale = sleeveScale.x; sleevePart.yScale = sleeveScale.y; sleevePart.zScale = sleeveScale.z;
            armPart.visible = armWasVisible;
            sleevePart.visible = sleeveWasVisible;
        }
    }

    /** {@return the native player renderer of the exact player entity, or {@code null} when it is not a player renderer} */
    @Nullable
    private static PlayerRenderer playerRenderer(LocalPlayer player) {
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        if (dispatcher == null) {
            return null;
        }
        if (dispatcher.getRenderer(player) instanceof PlayerRenderer renderer) {
            return renderer;
        }
        return null;
    }
}
