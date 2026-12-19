package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponArmArmor;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.network.QuantumAnimationPayload;
import dev.likeazusa2.mekanismarmory.common.network.QuantumCutPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Client side owner of the temporary Quantum Judgment action of the existing Atomic Edge.
 *
 * <p>The action is server authoritative: only an accepted {@code START} raises and holds the
 * sword, only an accepted {@code RELEASE} of the same action swings it once, and {@code CANCEL}
 * stops pose, rift and charge hum without any success effect. Nothing here changes gameplay, sends a
 * packet, drags the mouse or copies a vanilla model; the existing item stack is drawn through the
 * vanilla item renderer with its own display transforms exactly once.</p>
 *
 * <p>Lifecycle bound: a <em>held</em> action lives exactly as long as the player keeps holding a
 * valid native right-use of the sword. There is no age cut-off of a legitimate hold - only the
 * authoritative terminal stage, the exact action identity and client-side invalidation (death,
 * spectator, world change, disconnect, sword change, resource reload) end it. Only a
 * <em>released</em> action is bounded, by its own real animation duration.</p>
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class QuantumSlashRenderer {
    /** One vanilla, unmodified success sound: a single sweep whoosh per accepted release. */
    private static final SoundEvent RELEASE_SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.withDefaultNamespace("entity.player.attack.sweep"));
    private static final float RELEASE_SOUND_RANGE = 48F;
    /** A start whose authoritative tick is older than this is a stale receipt, not a new action. */
    private static final long MAX_START_AGE = 40L;
    /** A release whose authoritative tick is older than this is stale and never replays. */
    private static final long MAX_RELEASE_AGE = 20L;
    /** Extra ticks a released action may live past its own animation before it is dropped. */
    private static final long RELEASE_GRACE = 2L;

    /** Near-tip hint: six segments over at most .9 tick of the outward draw. */
    private static final int HINT_SEGMENTS = 6;
    private static final float HINT_TICKS = .9F;
    private static final float HINT_HEAD = .62F;
    private static final float HINT_WIDTH = .005F;

    /**
     * The near-tip hint shares the rift's additive, depth tested, colour-write-only pipeline, but
     * needs no shader of its own: its profile is baked into the vertex colours.
     */
    private static final RenderType HINT = RenderType.create("mekanismarmory_quantum_hint",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 512, false, true,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static final Map<UUID, Animation> ANIMATIONS = new HashMap<>();
    private static ClientLevel world;
    private static boolean renderingLevel;
    private static PreparedItem prepared;

    private QuantumSlashRenderer() {
    }

    // ------------------------------------------------------------------ frozen payload entry points

    /**
     * Applies one authoritative animation stage. Never throws, never renders; the render paths read
     * the state that was accepted here.
     *
     * @param payload frozen animation payload of the common network package
     */
    public static void setAnimation(QuantumAnimationPayload payload) {
        if (payload == null || !finite(payload)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        syncWorld(level);
        UUID uuid = payload.playerUuid();
        if (uuid == null) {
            return;
        }
        Animation current = ANIMATIONS.get(uuid);
        Entity entity = level.getEntity(payload.playerId());
        if (!(entity instanceof Player player) || !player.getUUID().equals(uuid) || player.level() != level) {
            // A cancel for an action whose player is already gone still has to drop the visuals.
            if (payload.stage() == QuantumAnimationPayload.Stage.CANCEL) {
                drop(payload);
            }
            return;
        }
        switch (payload.stage()) {
            case CANCEL -> drop(payload);
            case START -> {
                if (level.getGameTime() - payload.startTick() > MAX_START_AGE) {
                    return;
                }
                if (current != null && current.sequence >= payload.sequence()) {
                    // Duplicate, stale or out of order: never restarts or replays an action.
                    return;
                }
                Animation animation = new Animation(payload.playerId(), payload.sequence(), payload.startTick(),
                        payload.startYaw(), payload.startPitch());
                ANIMATIONS.put(uuid, animation);
                QuantumChargeSound.onStart(player, payload.sequence(), payload.startTick());
            }
            case RELEASE -> {
                if (current == null || !current.sameAction(payload) || current.released()) {
                    // No resurrection of a cancelled/released action and no replay of the rift.
                    return;
                }
                if (level.getGameTime() - payload.eventTick() > MAX_RELEASE_AGE) {
                    ANIMATIONS.remove(uuid);
                    QuantumChargeSound.onCancel(uuid, payload.sequence());
                    return;
                }
                current.release(payload.eventTick(), payload.eventYaw(), payload.eventPitch());
                QuantumChargeSound.onStop(uuid, payload.sequence());
                int side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
                QuantumSwordPose.Aim aim = QuantumSwordPose.aim(current.startYaw, current.startPitch,
                        payload.eventYaw(), payload.eventPitch(), side);
                // Only the caster ever opens a world rift, in their own first or third person view.
                // Player animations, the release sound and the target cuts stay shared.
                if (minecraft.player != null && minecraft.player.getUUID().equals(uuid)) {
                    boolean firstPerson = minecraft.options.getCameraType().isFirstPerson();
                    QuantumRiftRenderer.onRelease(uuid, payload.sequence(), player.getEyePosition(), aim,
                            payload.eventTick(), firstPerson);
                }
                playReleaseSound(level, player);
            }
        }
    }

    /**
     * Forwards one confirmed cut to the mesh owner. This class never captures or cuts anything
     * itself.
     *
     * @param payload frozen cut payload of the common network package
     */
    public static void addCut(QuantumCutPayload payload) {
        if (payload == null) {
            return;
        }
        QuantumFragments.queue(payload);
    }

    /** Drops every client visual of this action. Called by the client reload listener as well. */
    public static void onResourceReload() {
        clearAll();
    }

    private static void drop(QuantumAnimationPayload payload) {
        UUID uuid = payload.playerUuid();
        if (uuid == null) {
            return;
        }
        QuantumRiftRenderer.onCancel(uuid, payload.sequence());
        QuantumChargeSound.onCancel(uuid, payload.sequence());
        Animation current = ANIMATIONS.get(uuid);
        if (current != null && current.sameAction(payload)) {
            ANIMATIONS.remove(uuid);
        }
        if (prepared != null && prepared.player().getUUID().equals(uuid)) {
            prepared = null;
        }
    }

    private static boolean finite(QuantumAnimationPayload payload) {
        return Float.isFinite(payload.startYaw()) && Float.isFinite(payload.startPitch())
                && Float.isFinite(payload.eventYaw()) && Float.isFinite(payload.eventPitch());
    }

    private static void playReleaseSound(ClientLevel level, Player player) {
        LocalPlayer local = Minecraft.getInstance().player;
        if (local != null && local.distanceToSqr(player) > RELEASE_SOUND_RANGE * RELEASE_SOUND_RANGE) {
            return;
        }
        level.playLocalSound(player.getX(), player.getY(), player.getZ(), RELEASE_SOUND, SoundSource.PLAYERS, 1F, 1F, false);
    }

    // ------------------------------------------------------------------ first person

    /**
     * First-person hand pose. The action draw cancels the vanilla item draw and redraws the very
     * same stack through the vanilla item-in-hand renderer with a temporary rigid pose only.
     *
     * <p>Order matters: the solved delta is pushed <em>before</em> the vanilla hand anchor, so the
     * rendered hand frame is {@code A * T(anchor) * display}, which is exactly the space the pose
     * was solved in. At idle {@code A} is the identity, so the sword is the untouched vanilla hold.</p>
     */
    @SubscribeEvent
    public static void poseFirstPersonSword(RenderHandEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        float partial = event.getPartialTick();
        Animation animation = active(player, partial, true);
        if (animation == null) {
            return;
        }
        if (!animation.released() && frameTime(player, partial) <= animation.startTick + .05) {
            return;
        }
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (event.getItemStack().isEmpty() && player.getOffhandItem().isEmpty()) {
                event.setCanceled(true);
            }
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AtomicEdgeItem) || !(event.getItemStack().getItem() instanceof AtomicEdgeItem)) {
            return;
        }
        if (!(minecraft.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) {
            return;
        }
        int side = side(player);
        ItemDisplayContext context = side > 0 ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                : ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
        BakedModel model = minecraft.getItemRenderer().getModel(stack, player.level(), player, player.getId());
        PoseStack pose = event.getPoseStack();
        // Projection of this very hand frame: FOV, aspect, view rotation and the current hand pose.
        Matrix4f clip = handClip(pose);
        Vec3 anchor = firstPersonAnchor(side, event.getEquipProgress());
        QuantumSwordPose.Rest rest = firstPersonRest(model, context, side < 0, anchor);
        QuantumSwordPose.Motion motion = motion(player, animation, partial);
        QuantumSwordPose.Cut cut = motion.released() && motion.slashAge() > 0F
                ? QuantumSwordPose.cut(rest, motion.aim(), side, clip) : null;
        QuantumSwordPose.Pose solved = QuantumSwordPose.solveFirstPerson(rest, motion, side, cut);
        Matrix4f handMatrix = new Matrix4f(pose.last().pose());

        event.setCanceled(true);
        pose.pushPose();
        try {
            solved.apply(pose);
            pose.translate(anchor.x, anchor.y, anchor.z);
            minecraft.gameRenderer.itemInHandRenderer.renderItem(player, stack, context, side < 0, pose,
                    event.getMultiBufferSource(), event.getPackedLight());
        } finally {
            pose.popPose();
        }

        if (cut != null) {
            calibrateRift(cut, clip, animation.sequence);
            drawLeadingEdge(cut, motion.slashAge(), animation.sequence, handMatrix, event.getMultiBufferSource());
        }
        if (player.isInvisible()) {
            return;
        }
        drawFirstPersonArms(player, renderer, solved, motion, side, pose, event);
    }

    private static Vec3 firstPersonAnchor(int side, float equipProgress) {
        return new Vec3(side * .56, -.52F - equipProgress * .6F, -.72);
    }

    /**
     * Rest frame of the first-person hand: the vanilla anchor and the model's display transform for
     * this context, i.e. the space the action delta lives in.
     */
    private static QuantumSwordPose.Rest firstPersonRest(BakedModel model, ItemDisplayContext context,
                                                         boolean leftHand, Vec3 anchor) {
        PoseStack stack = new PoseStack();
        stack.translate(anchor.x, anchor.y, anchor.z);
        model.getTransforms().getTransform(context).apply(leftHand, stack);
        return QuantumSwordPose.Rest.of(new Matrix4f(stack.last().pose()));
    }

    /** {@code Proj * ModelView * handPoseStack} of the current hand frame. */
    private static Matrix4f handClip(PoseStack pose) {
        Matrix4f clip = new Matrix4f(RenderSystem.getProjectionMatrix());
        clip.mul(RenderSystem.getModelViewMatrix());
        clip.mul(pose.last().pose());
        return clip.isFinite() ? clip : null;
    }

    private static void drawFirstPersonArms(LocalPlayer player, PlayerRenderer renderer, QuantumSwordPose.Pose solved,
                                            QuantumSwordPose.Motion motion, int side, PoseStack pose,
                                            RenderHandEvent event) {
        PlayerModel<?> model = renderer.getModel();
        HumanoidArm mainArm = player.getMainArm();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        Vec3 mainShoulder = new Vec3(side * .60, -.80, -.49);
        drawArm(player, model, mainArm, mainShoulder, solved.grip(), pose, buffers, light);
        if (!player.getOffhandItem().isEmpty()) {
            return;
        }
        float blend = QuantumSwordPose.supportBlend(motion.slashAge());
        if (blend <= .001F) {
            return;
        }
        HumanoidArm off = mainArm.getOpposite();
        Vec3 offShoulder = new Vec3(-side * .57, -.80, -.52);
        Vec3 hidden = new Vec3(-side * .70, -1.15, -.80);
        Vec3 target = hidden.lerp(solved.offGrip(), blend);
        drawArm(player, model, off, offShoulder, target, pose, buffers, light);
    }

    /**
     * Handles the world rift's one-shot calibration: the projected start and end of the blade's own
     * outward path are handed to the rift, which lays the fixed world slit on that call.
     */
    private static void calibrateRift(QuantumSwordPose.Cut cut, Matrix4f clip, int sequence) {
        if (cut == null || clip == null) {
            return;
        }
        if (!QuantumRiftRenderer.awaitingCalibration(sequence)) {
            return;
        }
        QuantumRiftRenderer.calibrateFirstPerson(sequence, clip,
                cut.edge(QuantumSwordPose.FIRST_PERSON_SETUP_TICKS),
                cut.edge(QuantumSwordPose.FIRST_PERSON_SLASH_TICKS));
    }

    /**
     * Short layered near-tip mark, only during the outward draw, sharing the release basis, the tilt
     * and the rift's own completion fade. It never draws on the recovery.
     */
    private static void drawLeadingEdge(QuantumSwordPose.Cut cut, float age, int sequence, Matrix4f matrix,
                                        MultiBufferSource buffers) {
        float setup = QuantumSwordPose.FIRST_PERSON_SETUP_TICKS;
        float sweepEnd = QuantumSwordPose.FIRST_PERSON_SLASH_TICKS;
        if (age < setup || age > sweepEnd) {
            return;
        }
        // A short trailing window of the outward draw, bounded per frame so the mark stays short even
        // when the drawn front jumps between sparse frames.
        float start = Math.max(setup, age - HINT_TICKS);
        float span = age - start;
        if (span <= .02F) {
            return;
        }
        float ramp = Mth.clamp((age - setup) / .35F, 0F, 1F)
                * QuantumRiftRenderer.leadingEdgeOpacity(sequence, age);
        if (ramp <= 0F) {
            return;
        }
        // The head stays behind the seam the world rift has already opened.
        float head = Math.min(age, start + span * HINT_HEAD);
        VertexConsumer consumer = buffers.getBuffer(HINT);
        Vec3 after = cut.edge(head);
        for (int layer = 0; layer < 3; layer++) {
            float width = HINT_WIDTH * (switch (layer) {
                case 0 -> QuantumRiftRenderer.GLOW_HALF_WIDTH / QuantumRiftRenderer.BODY_HALF_WIDTH;
                case 1 -> 1F;
                default -> QuantumRiftRenderer.CORE_HALF_WIDTH / QuantumRiftRenderer.BODY_HALF_WIDTH;
            });
            float alpha = switch (layer) {
                case 0 -> .20F;
                case 1 -> .50F;
                default -> .90F;
            };
            int rgb = switch (layer) {
                case 0 -> QuantumRiftRenderer.GLOW_RGB;
                case 1 -> QuantumRiftRenderer.BODY_RGB;
                default -> QuantumRiftRenderer.CORE_RGB;
            };
            int red = rgb >> 16 & 255, green = rgb >> 8 & 255, blue = rgb & 255;
            for (int i = 0; i < HINT_SEGMENTS; i++) {
                float u0 = (float) i / HINT_SEGMENTS;
                float u1 = (float) (i + 1) / HINT_SEGMENTS;
                float a0 = Mth.lerp(u0, start, head);
                float a1 = Mth.lerp(u1, start, head);
                Vec3 p0 = cut.edge(a0);
                Vec3 p1 = cut.edge(a1);
                Vec3 t0 = hintTangent(cut, a0, start, after, head);
                Vec3 t1 = hintTangent(cut, a1, start, after, head);
                // Width tapers toward the trailing end so the leading tip stays sharp.
                Vec3 n0 = perpendicular(t0).scale(width * (.25F + .75F * u0) * ramp);
                Vec3 n1 = perpendicular(t1).scale(width * (.25F + .75F * u1) * ramp);
                float alpha0 = alpha * ramp * u0;
                float alpha1 = alpha * ramp * u1;
                hintVertex(consumer, matrix, p0.add(n0), red, green, blue, 0F);
                hintVertex(consumer, matrix, p1.add(n1), red, green, blue, 0F);
                hintVertex(consumer, matrix, p1, red, green, blue, alpha1);
                hintVertex(consumer, matrix, p0, red, green, blue, alpha0);
                hintVertex(consumer, matrix, p0, red, green, blue, alpha0);
                hintVertex(consumer, matrix, p1, red, green, blue, alpha1);
                hintVertex(consumer, matrix, p1.subtract(n1), red, green, blue, 0F);
                hintVertex(consumer, matrix, p0.subtract(n0), red, green, blue, 0F);
            }
        }
    }

    /** Projected tangent of the blade edge, so a narrow mark stays visible when the sword moves in depth. */
    private static Vec3 hintTangent(QuantumSwordPose.Cut cut, float age, float start, Vec3 after, float head) {
        Vec3 a = cut.edge(Math.max(start, age - .05F));
        Vec3 b = head < age ? cut.edge(Math.min(head, age + .05F)) : after;
        Vec3 delta = b.subtract(a);
        if (delta.lengthSqr() < 1.0E-8) {
            delta = after.subtract(cut.edge(start));
        }
        return delta;
    }

    private static Vec3 perpendicular(Vec3 tangent) {
        Vec3 normal = new Vec3(-tangent.y, tangent.x, 0);
        return normal.lengthSqr() < 1.0E-8 ? new Vec3(0, 1, 0) : normal.normalize();
    }

    private static void hintVertex(VertexConsumer consumer, Matrix4f matrix, Vec3 point, int red, int green,
                                   int blue, float alpha) {
        consumer.addVertex(matrix, (float) point.x, (float) point.y, (float) point.z)
                .setColor(red, green, blue, (int) (Mth.clamp(alpha, 0F, 1F) * 255F));
    }

    /**
     * Draws one arm and its sleeve of the existing player model between two camera-space points and
     * restores every changed part value in {@code finally}, so the next frame starts from the vanilla
     * values again.
     */
    private static void drawArm(AbstractClientPlayer player, PlayerModel<?> model, HumanoidArm arm, Vec3 shoulder,
                                Vec3 target, PoseStack pose, MultiBufferSource buffers, int light) {
        ModelPart part = arm(model, arm);
        ModelPart sleeve = sleeve(model, arm);
        var oldPart = part.storePose();
        var oldSleeve = sleeve.storePose();
        boolean oldVisible = part.visible;
        boolean oldSleeveVisible = sleeve.visible;
        float oldX = part.xScale;
        float oldY = part.yScale;
        float oldZ = part.zScale;
        float sleeveX = sleeve.xScale;
        float sleeveY = sleeve.yScale;
        float sleeveZ = sleeve.zScale;
        try {
            alignArm(part, gripVector(player, arm), shoulder, target);
            sleeve.copyFrom(part);
            part.visible = true;
            sleeve.visible = player.isModelPartShown(arm == HumanoidArm.RIGHT
                    ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE);
            // Keep the solved hand pose while using the current chest piece on both arms.
            if (WeaponArmArmor.render(pose, buffers, light, player, model, arm)) {
                return;
            }
            ResourceLocation skin = player.getSkin().texture();
            part.render(pose, buffers.getBuffer(RenderType.entitySolid(skin)), light, OverlayTexture.NO_OVERLAY);
            sleeve.render(pose, buffers.getBuffer(RenderType.entityTranslucent(skin)), light, OverlayTexture.NO_OVERLAY);
        } finally {
            part.loadPose(oldPart);
            sleeve.loadPose(oldSleeve);
            part.xScale = oldX;
            part.yScale = oldY;
            part.zScale = oldZ;
            sleeve.xScale = sleeveX;
            sleeve.yScale = sleeveY;
            sleeve.zScale = sleeveZ;
            part.visible = oldVisible;
            sleeve.visible = oldSleeveVisible;
        }
    }

    /** Rotates one arm cuboid from its shoulder onto the grip point, stretching it to reach only. */
    private static void alignArm(ModelPart part, Vector3f grip, Vec3 shoulder, Vec3 target) {
        Vec3 toHand = target.subtract(shoulder);
        if (toHand.lengthSqr() < 1.0E-8 || grip.y <= 1.0E-4F) {
            return;
        }
        Vec3 direction = toHand.normalize();
        part.yScale = (float) Math.max(.25, toHand.length() / grip.y);
        Quaternionf rotation = new Quaternionf().rotationTo(0F, 1F, 0F, (float) direction.x, (float) direction.y,
                (float) direction.z);
        Vector3f offset = rotation.transform(new Vector3f(grip.x * part.xScale, grip.y * part.yScale,
                grip.z * part.zScale));
        Vector3f angles = rotation.getEulerAnglesZYX(new Vector3f());
        part.setPos((float) (target.x - offset.x) * 16F, (float) (target.y - offset.y) * 16F,
                (float) (target.z - offset.z) * 16F);
        part.xRot = angles.x;
        part.yRot = angles.y;
        part.zRot = angles.z;
    }

    /** Local hand grip of one arm cuboid, in the part's own unscaled space. */
    private static Vector3f gripVector(AbstractClientPlayer player, HumanoidArm arm) {
        float center = player.getSkin().model() == PlayerSkin.Model.SLIM ? .5F : 1F;
        return new Vector3f((arm == HumanoidArm.RIGHT ? -center : center) / 16F, 8.25F / 16F, 0F);
    }

    /**
     * The same grip including any scale the part carries: the arm length the third-person reach
     * sphere uses, i.e. the untouched vanilla arm length.
     */
    private static Vector3f scaledGripVector(AbstractClientPlayer player, HumanoidArm arm, ModelPart part) {
        Vector3f grip = gripVector(player, arm);
        return new Vector3f(grip.x * part.xScale, grip.y * part.yScale, grip.z * part.zScale);
    }

    // ------------------------------------------------------------------ third person

    /**
     * Tail of {@code PlayerModel#setupAnim}. Only the arms of a player with an active action are
     * changed; every other player model, every preview and the next frame stay vanilla because the
     * vanilla values are recomputed by {@code setupAnim} before this runs.
     *
     * <p>One solve produces the sword pose and both arm targets: the sword is translated until its
     * main (and, when free, support) grip sits on the arm's own reach, and the arms are then rotated
     * only. No arm is translated or stretched, and the held item draw consumes exactly this pose.</p>
     *
     * @param model  the player model that was just set up
     * @param player the player being rendered
     */
    public static void posePlayerModel(PlayerModel<?> model, AbstractClientPlayer player) {
        prepared = null;
        if (!renderingLevel) {
            return;
        }
        float partial = partial();
        Animation animation = active(player, partial, false);
        if (animation == null) {
            return;
        }
        if (!animation.released() && frameTime(player, partial) <= animation.startTick + .05) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AtomicEdgeItem)) {
            return;
        }
        int side = side(player);
        HumanoidArm mainArm = player.getMainArm();
        HumanoidArm offArm = mainArm.getOpposite();
        ItemDisplayContext context = side > 0 ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        Minecraft minecraft = Minecraft.getInstance();
        BakedModel baked = minecraft.getItemRenderer().getModel(stack, player.level(), player, player.getId());

        // The vanilla hand frame of this frame, captured before the arm rotation is solved.
        PoseStack hand = new PoseStack();
        model.translateToHand(mainArm, hand);
        hand.mulPose(Axis.XP.rotationDegrees(-90F));
        hand.mulPose(Axis.YP.rotationDegrees(180F));
        hand.translate(side / 16F, .125F, -.625F);
        Matrix4f handMatrix = new Matrix4f(hand.last().pose());
        PoseStack full = new PoseStack();
        full.mulPose(handMatrix);
        baked.getTransforms().getTransform(context).apply(side < 0, full);

        QuantumSwordPose.Rest rest = QuantumSwordPose.Rest.of(new Matrix4f(full.last().pose()));
        QuantumSwordPose.Motion motion = motion(player, animation, partial);
        QuantumSwordPose.Pose solved = QuantumSwordPose.solveThirdPerson(rest, motion, side);

        ModelPart mainPart = arm(model, mainArm);
        ModelPart offPart = arm(model, offArm);
        Vector3f mainGrip = scaledGripVector(player, mainArm, mainPart);
        Vector3f offGrip = scaledGripVector(player, offArm, offPart);
        float blend = player.getOffhandItem().isEmpty() ? QuantumSwordPose.thirdPersonSupport(motion) : 0F;
        QuantumSwordPose.Pose fitted = QuantumSwordPose.fit(solved,
                origin(mainPart), mainGrip.length(),
                origin(offPart), offGrip.length(),
                player.getOffhandItem().isEmpty(), blend);

        aimArm(mainPart, mainGrip, fitted.grip(), 1F);
        sleeve(model, mainArm).copyFrom(mainPart);
        if (blend > .001F) {
            aimArm(offPart, offGrip, fitted.offGrip(), blend);
            sleeve(model, offArm).copyFrom(offPart);
        }
        prepared = new PreparedItem(model, player, stack, fitted, handMatrix, context, side);
    }

    /**
     * Draws the action sword in third person, replacing the vanilla held item draw of this frame.
     * The pose is the exact one the arms were aimed at, so the hands track the sword.
     *
     * @return true when the vanilla draw must be cancelled
     */
    public static boolean drawPlayerSword(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack,
                                          HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light) {
        PreparedItem item = prepared;
        if (item == null || item.player() != player || item.model() != model || item.stack() != stack
                || arm != player.getMainArm() || !(stack.getItem() instanceof AtomicEdgeItem)) {
            return false;
        }
        prepared = null;
        pose.pushPose();
        try {
            item.pose().apply(pose);
            pose.mulPose(item.hand());
            Minecraft.getInstance().gameRenderer.itemInHandRenderer.renderItem(player, stack, item.context(), item.side() < 0,
                    pose, buffers, light);
        } finally {
            pose.popPose();
        }
        return true;
    }

    /** Model-space origin of one arm part (the fixed native shoulder). */
    private static Vec3 origin(ModelPart part) {
        return new Vec3(part.x / 16D, part.y / 16D, part.z / 16D);
    }

    /**
     * Rotates one arm so its own hand point lands on {@code target}, blended from the vanilla
     * rotation by {@code blend}. Only the rotation changes: the part's position and every scale stay
     * at their vanilla values.
     */
    private static void aimArm(ModelPart part, Vector3f grip, Vec3 target, float blend) {
        if (blend <= .001F) {
            return;
        }
        Quaternionf vanilla = new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
        Vec3 toTarget = target.subtract(origin(part));
        if (toTarget.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 direction = toTarget.normalize();
        Vector3f local = vanilla.transform(grip);
        if (local.lengthSquared() < 1.0E-8F) {
            return;
        }
        local.normalize();
        Quaternionf aimed = new Quaternionf().rotationTo(local.x, local.y, local.z,
                (float) direction.x, (float) direction.y, (float) direction.z).mul(vanilla);
        Quaternionf result = new Quaternionf(vanilla).slerp(aimed, Mth.clamp(blend, 0F, 1F));
        Vector3f angles = result.getEulerAnglesZYX(new Vector3f());
        part.xRot = angles.x;
        part.yRot = angles.y;
        part.zRot = angles.z;
    }

    private static ModelPart arm(PlayerModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
    }

    private static ModelPart sleeve(PlayerModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.RIGHT ? model.rightSleeve : model.leftSleeve;
    }

    // ------------------------------------------------------------------ shared state

    private static Animation active(Player player, float partial, boolean firstPerson) {
        // The first-person hand is drawn by GameRenderer after the level pass, the player model only
        // during a real world entity pass; the flag keeps inventory/preview models vanilla.
        if (!firstPerson && !renderingLevel) {
            return null;
        }
        if (world == null || player.level() != world) {
            return null;
        }
        if (player.isSpectator() || !player.isAlive()) {
            return null;
        }
        if (!(player.getMainHandItem().getItem() instanceof AtomicEdgeItem)) {
            return null;
        }
        Animation animation = ANIMATIONS.get(player.getUUID());
        if (animation == null) {
            return null;
        }
        if (!animation.released()) {
            return animation;
        }
        return frameTime(player, partial) - animation.releaseTick <= QuantumSwordPose.releaseDuration(firstPerson)
                ? animation : null;
    }

    private static QuantumSwordPose.Motion motion(Player player, Animation animation, float partial) {
        double now = frameTime(player, partial);
        boolean released = animation.released();
        float yaw = released ? animation.releaseYaw : player.getYRot();
        float pitch = released ? animation.releasePitch : player.getXRot();
        QuantumSwordPose.Aim aim = QuantumSwordPose.aim(animation.startYaw, animation.startPitch, yaw, pitch,
                side(player));
        float raiseAge = (float) Math.max(0, (released ? animation.releaseTick : now) - animation.startTick);
        float slashAge = released ? (float) Math.max(0, now - animation.releaseTick) : -1F;
        return new QuantumSwordPose.Motion(aim, raiseAge, slashAge, released);
    }

    private static int side(Player player) {
        return player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
    }

    private static float partial() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    private static double frameTime(Player player, float partial) {
        return player.level().getGameTime() + (double) partial;
    }

    // ------------------------------------------------------------------ frame events and cleanup

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
            renderingLevel = true;
            return;
        }
        if (stage == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            renderingLevel = false;
            return;
        }
        if (stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        if (minecraft.level == null) {
            if (world != null) {
                clearAll();
            }
            return;
        }
        syncWorld(minecraft.level);
        prune(minecraft.level);
        QuantumRiftRenderer.render(event);
    }

    /**
     * Keeps the animation state bounded by <em>validity</em>, never by an arbitrary hold age: a held
     * action lives while its player is present, alive, not a spectator and still holding the sword.
     * Only a released action is additionally bounded, by its own animation duration.
     */
    private static void prune(ClientLevel level) {
        ANIMATIONS.entrySet().removeIf(entry -> {
            Animation animation = entry.getValue();
            Player player = level.getPlayerByUUID(entry.getKey());
            if (player == null || !player.isAlive() || player.isSpectator()
                    || !(player.getMainHandItem().getItem() instanceof AtomicEdgeItem)) {
                return true;
            }
            return animation.released() && level.getGameTime() - animation.releaseTick
                    > QuantumSwordPose.releaseDuration() + RELEASE_GRACE;
        });
        if (prepared != null && (prepared.player().isRemoved()
                || level.getPlayerByUUID(prepared.player().getUUID()) != prepared.player())) {
            prepared = null;
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        QuantumChargeSound.tick();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            if (world != null) {
                clearAll();
            }
            return;
        }
        syncWorld(minecraft.level);
        prune(minecraft.level);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clearAll();
    }

    private static void syncWorld(ClientLevel level) {
        if (world == level) {
            return;
        }
        clearAll();
        world = level;
    }

    /** Drops pose, rift, charge hum and the mesh owner's world state. */
    private static void clearAll() {
        ANIMATIONS.clear();
        prepared = null;
        world = null;
        QuantumRiftRenderer.clearWorld();
        QuantumChargeSound.clearAll();
        QuantumFragments.clearWorld();
    }

    // ------------------------------------------------------------------ state records

    private static final class Animation {
        private final int playerId;
        private final int sequence;
        private final long startTick;
        private final float startYaw;
        private final float startPitch;
        private long releaseTick = Long.MIN_VALUE;
        private float releaseYaw;
        private float releasePitch;

        private Animation(int playerId, int sequence, long startTick, float startYaw, float startPitch) {
            this.playerId = playerId;
            this.sequence = sequence;
            this.startTick = startTick;
            this.startYaw = startYaw;
            this.startPitch = startPitch;
        }

        private boolean released() {
            return releaseTick != Long.MIN_VALUE;
        }

        /** Terminal updates only apply to the same sequence and the same start identity. */
        private boolean sameAction(QuantumAnimationPayload payload) {
            return payload.playerId() == playerId
                    && payload.sequence() == sequence
                    && payload.startTick() == startTick
                    && Float.compare(payload.startYaw(), startYaw) == 0
                    && Float.compare(payload.startPitch(), startPitch) == 0;
        }

        private void release(long tick, float yaw, float pitch) {
            releaseTick = tick;
            releaseYaw = yaw;
            releasePitch = pitch;
        }
    }

    private record PreparedItem(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack,
                                QuantumSwordPose.Pose pose, Matrix4f hand, ItemDisplayContext context, int side) {
    }
}
