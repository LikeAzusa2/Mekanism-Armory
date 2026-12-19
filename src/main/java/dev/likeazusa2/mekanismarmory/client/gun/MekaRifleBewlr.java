package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.client.gun.GunPartModels.Part;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Block-entity-without-level renderer of the Meka-Rifle: draws the seven independently baked part models of the rifle in one
 * shared item space.
 *
 * <p>The main rifle item model is forced to {@code isCustomRenderer} by {@link GunModelRegistry}, so {@link ItemRenderer}
 * applies the rifle's authored item display transforms and the custom-renderer coordinate shift before calling this
 * renderer. Inside, every part's baked quads are drawn directly in that already-transformed space, so the authored display
 * transforms are applied exactly once, and each part model is rendered through
 * {@link ItemRenderer#renderModelLists(BakedModel, ItemStack, int, int, PoseStack, VertexConsumer)}, which handles all
 * directional quads, tints and the full textured vertex attribute set.
 *
 * <h2>Animation authority</h2>
 * Animation state is read per shooter from {@link GunClientState}, never from a shared "local" value:
 * <ul>
 *     <li>first person: the local player, because only the local player's own hands are rendered there;</li>
 *     <li>third person: the player currently being rendered, tracked by {@link GunRenderContext} from the native
 *         {@link net.neoforged.neoforge.client.event.RenderPlayerEvent.Pre}/{@code Post} pair, so an observed player's
 *         recoil and reload are that player's own;</li>
 *     <li>GUI, ground and fixed contexts: no animation at all, so neither the local player's reload nor recoil leaks into an
 *         item preview or a dropped item.</li>
 * </ul>
 *
 * <p>A part that is genuinely absent is logged once and drawn with the native missing model at that part's position; no
 * generated box gun and no hand-written incomplete vertices are ever produced.
 *
 * <p>The reload motion of the attachment parts is not authored here: it is sampled from
 * {@link MekaRifleReloadTrajectory}, the single curve the support arm in both first and third person also follows, so the part
 * and the hand carrying it are always at the same point of the same path.
 */
public final class MekaRifleBewlr extends BlockEntityWithoutLevelRenderer {
    static final float RECOIL_PITCH_DEGREES = 3.5F;

    private static final Logger LOGGER = LogUtils.getLogger();
    /** Parts already reported missing, so a missing resource logs once per model bake. */
    private static final Set<Part> REPORTED_MISSING = EnumSet.noneOf(Part.class);
    /**
     * Primary-grip pivot in this renderer's pose space. The baked OBJ geometry is translated by +[0.5,0.5,0.5] and the item
     * renderer applies a -0.5 shift before calling this renderer, which puts the authoring origin (the primary grip) at
     * (0.5,0.5,0.5) here. Mechanical recoil rotations pivot around this point so the rifle does not orbit a corner.
     */
    private static final float GRIP_PIVOT_X = 0.5F;
    private static final float GRIP_PIVOT_Y = 0.5F;
    private static final float GRIP_PIVOT_Z = 0.5F;

    @Nullable
    private static MekaRifleBewlr instance;

    public MekaRifleBewlr() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    /** {@return the shared BEWLR instance, created lazily on the client} */
    public static MekaRifleBewlr get() {
        if (instance == null) {
            instance = new MekaRifleBewlr();
        }
        return instance;
    }

    /** Clears the log-once state of missing parts; called after every new bake so a recovered part stops being reported. */
    public static void resetMissingReports() {
        REPORTED_MISSING.clear();
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
                             int light, int overlay) {
        UUID shooter = shooterFor(context);
        MekaRifleArmPose.Frame frame = context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
              || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND ? GunRenderContext.sample(MekaRifleArmPose.Frame.class) : null;
        float recoil = frame != null ? frame.recoil() : shooter == null ? 0F : GunClientState.recoilFor(shooter);
        //The attachment motion is the shared reload trajectory, sampled once for this render: the very same sample is what the
        //support arm reaches for, so a part and a hand can never animate along different paths.
        MekaRifleReloadTrajectory.Sample reload = frame != null ? frame.reload() : MekaRifleReloadTrajectory.sample(shooter, stack);
        int magazineCapacity = dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(GunState.maxRounds(stack),
              shooter == null ? 0 : GunClientState.replacementCapacityFor(shooter),
              reload != null && reload.slot() == GunState.MAGAZINE ? reload.progress()
                    : shooter != null && GunClientState.isReloadingFor(shooter) && GunClientState.reloadProgressFor(shooter) >= 1 ? 1 : 0);

        ItemRenderer itemRenderer = Minecraft.getInstance().getItemRenderer();
        for (Part part : Part.values()) {
            if (part == Part.MAGAZINE && magazineCapacity == 0) continue;
            BakedModel model = part == Part.MAGAZINE
                  && magazineCapacity == dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem.HIGH_CAPACITY
                  ? GunPartModels.getHighCapacityMagazine() : GunPartModels.get(part);
            if (model == null) {
                reportMissing(part);
                model = Minecraft.getInstance().getModelManager().getMissingModel();
            }
            pose.pushPose();
            try {
                applyAnimation(pose, part, reload, recoil);
                VertexConsumer consumer = buffers.getBuffer(Sheets.translucentItemSheet());
                itemRenderer.renderModelLists(model, stack, light, overlay, pose, consumer);
                if (part == Part.BARREL) {
                    dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects.render(shooter,
                          dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle.Kind.RIFLE, context, pose, buffers);
                }
                if (part == Part.MAGAZINE && reload != null && reload.slot() == GunState.MAGAZINE && shooter != null) {
                    var kind = GunClientState.reloadKindFor(shooter);
                    if (kind == dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.LOOSE || kind == dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.FILL_SWAP) {
                        float roundProgress = dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline.roundProgress(
                              GunClientState.reloadElapsedFor(shooter), GunClientState.plannedRoundsFor(shooter), 16, 2);
                        if (roundProgress >= 0) {
                            net.minecraft.world.item.Item roundItem = switch (GunClientState.reloadModeFor(shooter)) {
                                case ARMOR_PIERCING -> dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems.ARMOR_PIERCING_ROUND.get();
                                case EXPLOSIVE -> dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems.EXPLOSIVE_ROUND.get();
                                default -> dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems.NORMAL_ROUND.get();
                            };
                            pose.translate(.5, .53 + .15 * (1 - roundProgress), .2);
                            // Lay the upright item along the magazine, with its tip pointing forward (-Z).
                            pose.mulPose(Axis.XP.rotationDegrees(-90));
                            pose.scale(.24F, .24F, .24F);
                            itemRenderer.renderStatic(new ItemStack(roundItem), ItemDisplayContext.FIXED, light, overlay, pose, buffers,
                                  Minecraft.getInstance().level, 0);
                        }
                    }
                }
            } finally {
                pose.popPose();
            }
        }
    }

    /** The shared trajectory reaches its detached midpoint at exactly 0.5, including the loose-loading hold. */

    /**
     * {@return the shooter whose animation state this render must use}.
     *
     * <p>First person is always the local player. Third person is the player the native player renderer is currently
     * drawing. Every other context (GUI, ground, fixed, head, none) returns {@code null}, which disables animation.
     */
    @Nullable
    private static UUID shooterFor(ItemDisplayContext context) {
        if (context.firstPerson()) {
            LocalPlayer player = Minecraft.getInstance().player;
            return player == null ? null : player.getUUID();
        }
        if (context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
              || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) {
            return GunRenderContext.currentPlayer();
        }
        return null;
    }

    private static void reportMissing(Part part) {
        if (REPORTED_MISSING.add(part)) {
            LOGGER.error("Meka-Rifle part model {} is missing from the current resource set; drawing the native missing "
                  + "model at that part's position", part.location());
        }
    }

    /**
     * Applies the mechanical animation of one part.
     *
     * <p>Recoil moves the body and barrel backwards ({@code +Z}, because the rifle points along {@code -Z}) and kicks the
     * muzzle up. Reload moves only the attachment part that belongs to the current mode, and it moves it along
     * {@link MekaRifleReloadTrajectory}: the magazine is pulled out on its authored {@code [0,-8,1]} direction, the radiation
     * canister on {@code [-5,-2,0]} ({@code -X}) and the acid canister on {@code [5,-2,0]} ({@code +X}). Every other part stays
     * seat-fixed. The rotation pivots at the attachment's own seat, so the part swings a little as it leaves instead of orbiting
     * the rifle's origin.
     */
    private static void applyAnimation(PoseStack pose, Part part, MekaRifleReloadTrajectory.Sample reload, float recoil) {
        if (recoil > 0F && (part == Part.BODY || part == Part.BARREL)) {
            //Recoil moves the rifle back along +Z (forward is -Z) and kicks the muzzle up. In model coordinates (+Y up, -Z
            //forward) a POSITIVE rotation about X raises the muzzle, so the kick uses +X. The rotation pivots around the
            //primary grip, not the pose-space corner: the baked OBJ geometry carries a +[0.5,0.5,0.5] translation and the
            //item renderer applies a -0.5 shift before calling this renderer, so the grip sits at (0.5,0.5,0.5) in this pose
            //space. Rotating about that point keeps the grip fixed and the muzzle swings up cleanly.
            pose.translate(0F, 0F, 0.06F * recoil);
            pose.translate(GRIP_PIVOT_X, GRIP_PIVOT_Y, GRIP_PIVOT_Z);
            pose.mulPose(Axis.XP.rotationDegrees(RECOIL_PITCH_DEGREES * recoil));
            pose.translate(-GRIP_PIVOT_X, -GRIP_PIVOT_Y, -GRIP_PIVOT_Z);
        }
        if (reload == null || reload.amount() <= 0F || part != animatedPart(reload.slot())) {
            return;
        }
        //Move the part along the shared trajectory. The sample offset is in blocks relative to this renderer's origin, which is
        //the primary grip (the same origin the recoil pivot uses): translating by it is the whole attachment motion, and the
        //direction is fixed by the trajectory once, not by a per-part constant here.
        pose.translate(reload.offset().x, reload.offset().y, reload.offset().z);
        //A slight swing about the part's own removal axis, pivoting at the part's seat so it reads as being handled instead of
        //stiffly sliding.
        Vector3f pivot = seatPivot(reload.slot());
        pose.translate(pivot.x, pivot.y, pivot.z);
        pose.mulPose(new Quaternionf().setAngleAxis(reload.spin(), reload.axis().x, reload.axis().y, reload.axis().z));
        pose.translate(-pivot.x, -pivot.y, -pivot.z);
    }

    /** {@return the part a reload of the given loaded slot animates, or {@code null} when that slot has no part} */
    @Nullable
    private static Part animatedPart(int slot) {
        return switch (slot) {
            case GunState.MAGAZINE -> Part.MAGAZINE;
            case GunState.RADIATION_CANISTER -> Part.RADIATION_CANISTER;
            case GunState.ACID_CANISTER -> Part.ACID_CANISTER;
            default -> null;
        };
    }

    /**
     * {@return the seat of the given attachment in this renderer's pose space, which is the attachment's own anchor}
     *
     * <p>The baked geometry carries the OBJ {@code +[0.5,0.5,0.5]} block translation and the item renderer applies the matching
     * {@code -0.5} shift, so an anchor at authoring units {@code a} sits at {@code 0.5 + a/16} blocks here, the same conversion
     * the grip pivot uses ({@code 0 -> 0.5}).
     */
    private static Vector3f seatPivot(int slot) {
        float x;
        float y;
        float z;
        switch (slot) {
            case GunState.RADIATION_CANISTER -> {
                x = -2.72F;
                y = 1.5F;
                z = -6.1F;
            }
            case GunState.ACID_CANISTER -> {
                x = 2.72F;
                y = 1.5F;
                z = -6.1F;
            }
            default -> {
                x = 0F;
                y = -0.5F;
                z = -4.8F;
            }
        }
        return new Vector3f(GRIP_PIVOT_X + x / 16F, GRIP_PIVOT_Y + y / 16F, GRIP_PIVOT_Z + z / 16F);
    }
}
