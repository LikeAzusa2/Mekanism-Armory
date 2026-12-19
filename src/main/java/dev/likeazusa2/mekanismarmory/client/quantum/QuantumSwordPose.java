package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pose solver for the temporary Quantum Judgment action of the existing Atomic Edge.
 *
 * <h2>Frame contract</h2>
 *
 * <p>Every {@link Rest} point already contains the <em>whole</em> inherited vanilla transform of the
 * hand: the hand anchor / {@code translateToHand} chain <em>and</em> the model's own display matrix.
 * A {@link Pose} is therefore a <strong>rigid delta</strong> applied on top of that space:</p>
 *
 * <pre>
 *   A = T(pivot) &middot; R &middot; T(-rest.grip)          (unit scale, always)
 * </pre>
 *
 * <p>A point of the real model at hand-frame position {@code q} (i.e. {@code q} is what the item
 * pipeline produces for the raw OBJ vertex, before the action) renders at {@code A &middot; q}. At
 * idle {@code R} is the identity and {@code pivot == rest.grip()}, so {@code A} is the identity
 * matrix: the sword is pixel-identical to the normal hold and no second scale can ever be applied.
 * The inherited display scale ({@code .82} first person, {@code .85} third person) is already
 * inside {@link Rest} and is <em>not</em> repeated here.</p>
 *
 * <p>Because {@link Pose#apply} runs before the vanilla hand transform of the drawing path, the
 * vanilla {@code ItemRenderer} still applies the model's display transform exactly once.</p>
 *
 * <h2>Model layout (read only, {@code models/item/atomic_edge.obj})</h2>
 *
 * <pre>
 *   pommel bottom  y = -0.3125
 *   off-hand grip  y = -0.20
 *   main grip      y = -0.02
 *   blade root     y =  0.253125
 *   tip            y =  1.6875
 *   transverse max |x| = .205, |z| = .04375
 * </pre>
 *
 * <p>The quarter-blade pivot of the reference execution pose is adapted to this blade instead of
 * copied: {@link #PIVOT_Y} is 25% of <em>this</em> blade length away from <em>this</em> tip, the
 * exit/drop distances use this model's own tip, butt and transverse radius, and every angle is
 * produced by rotating the model's own measured axes. No Draconic Evolution coordinate, model class
 * or blade stretch is used anywhere.</p>
 */
public final class QuantumSwordPose {
    /** Ticks the action takes to raise the sword from the vanilla hold into the guard. */
    public static final float RAISE_TICKS = 5F;
    /** Ticks of the committed third-person slash. */
    public static final float SLASH_TICKS = 6F;
    /** Ticks of the committed first-person slash; the hand pose is shorter than the body. */
    public static final float FIRST_PERSON_SLASH_TICKS = 3F;
    /** Ticks the sword needs to fall back into the vanilla hold after the slash. */
    public static final float RECOVER_TICKS = 3F;
    /** Ticks of the continuous setup that turns the held sword into the cut orientation. */
    public static final float FIRST_PERSON_SETUP_TICKS = .75F;
    /** Tick at which the off-screen sword has fully dropped below the bottom edge. */
    public static final float LOWERED_TICK = 3.65F;
    /** Tick at which the below-screen travel back has finished and the rise to idle begins. */
    public static final float RISE_TICK = 4.60F;

    /** Main-hand grip on the model's local +Y axis. */
    public static final float GRIP_Y = -.02F;
    /** Support-hand grip, lower on the same axis. */
    public static final float OFF_GRIP_Y = -.2F;
    /** Blade root of the existing model (lowest blade_core vertex). */
    public static final float ROOT_Y = .253125F;
    /** Blade tip of the existing model (maximum y of {@code atomic_edge.obj}). */
    public static final float TIP_Y = 1.6875F;
    /** Lowest point of the pommel. */
    public static final float BUTT_Y = -.3125F;
    /**
     * Quarter-blade pivot: the reference pivot sits a quarter of the blade away from the tip toward
     * the root. Applied to the Atomic Edge measurements above, not to the reference blade numbers.
     */
    public static final float PIVOT_Y = TIP_Y + (ROOT_Y - TIP_Y) * .25F;
    /** Largest transverse distance of the model from its own long axis, in model units. */
    public static final float MODEL_RADIUS = .21F;

    /** Clamp of the shared pitch tilt, exactly the reference default. */
    public static final float MAX_PITCH_TILT = 40F;
    /** Clamp of the shared yaw turn, exactly the reference default. */
    public static final float MAX_TURN = 50F;
    /** Roll of the blade's flat toward the view, in degrees. */
    private static final double FACE_TILT_DEGREES = 7;

    private QuantumSwordPose() {
    }

    // ------------------------------------------------------------------ shared aim basis

    /**
     * The frozen aim basis shared with the common snapshot worker.
     *
     * @param forward {@code directionFromRotation(pitch, wrappedYaw)}
     * @param right   {@code (-cos(yaw), 0, -sin(yaw))}
     * @param up      {@code normalize(right cross forward)}
     * @param swipe   {@code right * (side * cos(tilt)) + up * sin(tilt)}
     * @param tilt    {@code clamp(startPitch - pitch, -40, +40)}
     * @param turn    {@code clamp(side * wrap(yaw - startYaw), -50, +50)}
     * @param side    {@code +1} for a right main arm, {@code -1} for a left main arm
     */
    public record Aim(Vec3 forward, Vec3 right, Vec3 up, Vec3 swipe, float tilt, float turn, int side) {

        public boolean finite() {
            return finite(forward) && finite(right) && finite(up) && finite(swipe)
                    && Float.isFinite(tilt) && Float.isFinite(turn);
        }

        private static boolean finite(Vec3 value) {
            return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
        }
    }

    /**
     * The shared aim basis: the default horizontal swipe with the pitch adjusted plane.
     *
     * @param startYaw   authoritative start yaw of the session
     * @param startPitch authoritative start pitch of the session
     * @param yaw        current (hold) or authoritative event (release) yaw
     * @param pitch      current (hold) or authoritative event (release) pitch
     * @param mainArm    main arm of the acting player, mirrored through {@code side}
     */
    public static Aim aim(float startYaw, float startPitch, float yaw, float pitch, HumanoidArm mainArm) {
        return aim(startYaw, startPitch, yaw, pitch, mainArm == HumanoidArm.RIGHT ? 1 : -1);
    }

    public static Aim aim(float startYaw, float startPitch, float yaw, float pitch, int side) {
        int sign = side >= 0 ? 1 : -1;
        float wrappedYaw = Mth.wrapDegrees(yaw);
        Vec3 forward = Vec3.directionFromRotation(pitch, wrappedYaw);
        double angle = Math.toRadians(wrappedYaw);
        Vec3 right = new Vec3(-Math.cos(angle), 0, -Math.sin(angle));
        Vec3 up = right.cross(forward);
        up = up.lengthSqr() < 1.0E-8 ? new Vec3(0, 1, 0) : up.normalize();
        float tilt = Mth.clamp(startPitch - pitch, -MAX_PITCH_TILT, MAX_PITCH_TILT);
        double slope = Math.toRadians(tilt);
        Vec3 swipe = right.scale(sign * Math.cos(slope)).add(up.scale(Math.sin(slope)));
        swipe = swipe.lengthSqr() < 1.0E-8 ? right.scale(sign) : swipe.normalize();
        float turn = Mth.clamp(sign * Mth.wrapDegrees(wrappedYaw - Mth.wrapDegrees(startYaw)), -MAX_TURN, MAX_TURN);
        return new Aim(forward, right, up, swipe, tilt, turn, sign);
    }

    // ------------------------------------------------------------------ rest frame

    /**
     * The sword as the vanilla pipeline already places it, in the space of the pose stack that the
     * action transform will be pushed onto. The four raw model axes are kept, so every real model
     * point (not only the anchors) can be mapped and compared with the drawn geometry.
     *
     * @param grip    main grip point
     * @param offGrip support grip point
     * @param tip     blade tip
     * @param butt    pommel bottom
     * @param pivot   quarter-blade pivot point
     * @param scale   uniform scale the inherited transform carries
     * @param radius  bounding radius around the main grip, scale and transverse size included
     * @param transverse transverse radius of the model around its own long axis, scale included
     * @param origin  hand-frame image of the model origin
     * @param xAxis   hand-frame image of the model +X axis (edge), scale included
     * @param yAxis   hand-frame image of the model +Y axis (blade), scale included
     * @param zAxis   hand-frame image of the model +Z axis (flat normal), scale included
     */
    public record Rest(Vec3 grip, Vec3 offGrip, Vec3 tip, Vec3 butt, Vec3 pivot, float scale, double radius,
                       double transverse, Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis) {

        /**
         * Reads the rest frame out of a matrix that already contains the complete vanilla hand and
         * display transform of the context being drawn.
         *
         * @param base {@code handAnchor * displayTransform} (no action transform, no renderer flip)
         */
        public static Rest of(Matrix4f base) {
            Vec3 origin = map(base, 0F, 0F, 0F);
            Vec3 xAxis = map(base, 1F, 0F, 0F).subtract(origin);
            Vec3 yAxis = map(base, 0F, 1F, 0F).subtract(origin);
            Vec3 zAxis = map(base, 0F, 0F, 1F).subtract(origin);
            Vec3 grip = origin.add(yAxis.scale(GRIP_Y));
            Vec3 offGrip = origin.add(yAxis.scale(OFF_GRIP_Y));
            Vec3 tip = origin.add(yAxis.scale(TIP_Y));
            Vec3 butt = origin.add(yAxis.scale(BUTT_Y));
            Vec3 pivot = origin.add(yAxis.scale(PIVOT_Y));
            float scale = (float) yAxis.length();
            if (!(scale > 1.0E-6F) || !Float.isFinite(scale)) {
                scale = 1F;
            }
            // Bound of every model point around the action's own anchor (the main grip): the
            // longitudinal reach to tip/butt plus the transverse radius of the model.
            double longitudinal = Math.max(tip.subtract(grip).length(), butt.subtract(grip).length());
            double transverse = MODEL_RADIUS * scale;
            double radius = Math.hypot(longitudinal, transverse);
            return new Rest(grip, offGrip, tip, butt, pivot, scale, radius, transverse, origin, xAxis, yAxis, zAxis);
        }

        private static Vec3 map(Matrix4f base, float x, float y, float z) {
            Vector3f out = base.transformPosition(new Vector3f(x, y, z));
            return new Vec3(out.x, out.y, out.z);
        }

        /** Hand-frame image of any point of the real model, e.g. a bound corner. */
        public Vec3 modelPoint(float x, float y, float z) {
            return origin.add(xAxis.scale(x)).add(yAxis.scale(y)).add(zAxis.scale(z));
        }

        /** Unit blade direction the inherited transform produces (model +Y). */
        public Vec3 blade() {
            return unit(yAxis, new Vec3(0, 1, 0));
        }

        /** Unit blade edge direction (model +X). */
        public Vec3 edge() {
            return unit(xAxis, new Vec3(1, 0, 0));
        }

        /** Unit blade flat normal (model +Z, {@code edge cross blade}). */
        public Vec3 normal() {
            Vec3 value = edge().cross(blade());
            return value.lengthSqr() < 1.0E-10 ? new Vec3(0, 0, 1) : value.normalize();
        }

        /** Distance main grip to tip of the real model, scale included. */
        public double length() {
            return tip.subtract(grip).length();
        }

        private static Vec3 unit(Vec3 value, Vec3 fallback) {
            return value.lengthSqr() < 1.0E-10 ? fallback : value.normalize();
        }
    }

    // ------------------------------------------------------------------ rigid delta pose

    /**
     * One solved action frame: a rigid delta of the sword around its main grip.
     *
     * <p>{@code point(q) == pivot + R * (q - rest.grip())} for any hand-frame point, which is exactly
     * {@link #matrix()} applied to {@code q}. There is no scale factor in the action at all.</p>
     */
    public static final class Pose {
        private final Rest rest;
        private final Vec3 pivot;
        private final Quaternionf rotation;

        private Pose(Rest rest, Vec3 pivot, Quaternionf rotation) {
            this.rest = rest;
            this.pivot = pivot;
            this.rotation = rotation;
        }

        /** The untouched vanilla hold: applying this pose is the identity transform. */
        public static Pose idle(Rest rest) {
            return new Pose(rest, rest.grip(), new Quaternionf());
        }

        /**
         * The pose that puts the main grip at {@code grip} and turns the model's own blade axis onto
         * {@code blade}, with the model's flat as close to {@code faceHint} as the blade axis allows.
         *
         * @param rest     rest frame of the drawn context
         * @param grip     hand-frame target of the main grip
         * @param blade    hand-frame target direction of the model's +Y axis
         * @param faceHint direction the flat (model +Z) should roughly point at
         */
        public static Pose oriented(Rest rest, Vec3 grip, Vec3 blade, Vec3 faceHint) {
            Vec3 up = normalized(blade, rest.blade());
            Vec3 face = faceHint.subtract(up.scale(faceHint.dot(up)));
            face = face.lengthSqr() < 1.0E-10 ? rest.normal() : face.normalize();
            Vec3 edge = up.cross(face);
            edge = edge.lengthSqr() < 1.0E-10 ? rest.edge() : edge.normalize();
            face = edge.cross(up).normalize();
            Matrix3f model = new Matrix3f()
                    .setColumn(0, vector(rest.edge()))
                    .setColumn(1, vector(rest.blade()))
                    .setColumn(2, vector(rest.normal()));
            Matrix3f target = new Matrix3f()
                    .setColumn(0, vector(edge))
                    .setColumn(1, vector(up))
                    .setColumn(2, vector(face));
            Matrix3f delta = target.mul(model.transpose());
            return new Pose(rest, grip, delta.getNormalizedRotation(new Quaternionf()));
        }

        public Rest rest() {
            return rest;
        }

        /** Hand-frame position of the main grip after the action transform. */
        public Vec3 grip() {
            return pivot;
        }

        /** Hand-frame position of the quarter-blade pivot after the action transform. */
        public Vec3 pivotPoint() {
            return point(rest.pivot());
        }

        /** Hand-frame position of the support grip after the action transform. */
        public Vec3 offGrip() {
            return point(rest.offGrip());
        }

        /** Hand-frame position of the blade tip after the action transform. */
        public Vec3 tip() {
            return point(rest.tip());
        }

        /** Hand-frame position of the pommel after the action transform. */
        public Vec3 butt() {
            return point(rest.butt());
        }

        /** Unit blade direction after the action transform. */
        public Vec3 blade() {
            Vector3f out = rotation.transform(vector(rest.blade()));
            return new Vec3(out.x, out.y, out.z);
        }

        public Vec3 point(Vec3 handFramePoint) {
            Vec3 local = handFramePoint.subtract(rest.grip());
            Vector3f out = rotation.transform(vector(local));
            return pivot.add(out.x, out.y, out.z);
        }

        /** The same rotation, with the main grip moved to {@code newGrip}. */
        public Pose at(Vec3 newGrip) {
            return new Pose(rest, newGrip, new Quaternionf(rotation));
        }

        /** The same rotation, translated by {@code offset}. */
        public Pose moved(Vec3 offset) {
            return new Pose(rest, pivot.add(offset), new Quaternionf(rotation));
        }

        /** Rigid interpolation of two poses (grip lerp, rotation slerp); never scales. */
        public Pose blend(Pose other, float amount) {
            float t = Mth.clamp(amount, 0F, 1F);
            if (t <= 0F) {
                return this;
            }
            if (t >= 1F) {
                return other;
            }
            return new Pose(rest, pivot.lerp(other.pivot, t), new Quaternionf(rotation).slerp(other.rotation, t));
        }

        /** The action delta as a matrix: {@code T(pivot) * R * T(-rest.grip)}. */
        public Matrix4f matrix() {
            return new Matrix4f()
                    .translate((float) pivot.x, (float) pivot.y, (float) pivot.z)
                    .rotate(rotation)
                    .translate((float) -rest.grip().x, (float) -rest.grip().y, (float) -rest.grip().z);
        }

        /**
         * Pushes the rigid delta. The caller runs this <em>before</em> the vanilla hand transform of
         * the context, so the inherited display transform keeps being applied exactly once.
         */
        public void apply(PoseStack pose) {
            pose.translate(pivot.x, pivot.y, pivot.z);
            pose.mulPose(rotation);
            pose.translate(-rest.grip().x, -rest.grip().y, -rest.grip().z);
        }
    }

    /** Motion snapshot of one action frame. */
    public record Motion(Aim aim, float raiseAge, float slashAge, boolean released) {

        public float ready() {
            return ease(raiseAge / RAISE_TICKS);
        }

        public boolean stillHolding() {
            return !released;
        }
    }

    // ------------------------------------------------------------------ first person

    /**
     * The committed first-person slash geometry, solved once per frame from the real projection.
     *
     * @param setup    the pose at the start of the outward draw
     * @param draw     unit rigid translation direction, {@code normalize(mainGrip - tip)}
     * @param distance blocks the whole sword travels so every point leaves one screen edge
     * @param drop     blocks the sword is lowered so the whole model is below the screen
     */
    public record Cut(Pose setup, Vec3 draw, double distance, double drop) {

        /** The rigid outward draw at a release age in {@code .75..3} ticks. */
        public Pose sweep(float age) {
            return setup.moved(draw.scale(distance * position(firstPersonSweep(age))));
        }

        /** The tip point the near-tip hint rides at any release age. */
        public Vec3 edge(float age) {
            return sweep(age).tip();
        }
    }

    /**
     * Solves the first-person slash: quarter-blade setup orientation from the real projection, the
     * rigid outward draw along {@code grip - tip}, and the below-screen drop of the recovery.
     *
     * @param rest  rest frame of the first-person context (hand anchor and display included)
     * @param aim   frozen release aim
     * @param side  {@code +1} right, {@code -1} left main arm
     * @param clip  projection &middot; modelview &middot; hand pose stack of this frame, or {@code null}
     * @return the solved cut; {@code clip == null} still yields a finite, bounded fallback
     */
    public static Cut cut(Rest rest, Aim aim, int side, Matrix4f clip) {
        double tilt = -5 + .15 * aim.tilt();
        double yaw = 90 + .085 * aim.turn();
        // The blade points across the view, the grip leads: the whole sword leaves one side edge
        // hilt first, tip last, because the draw direction is normalize(mainGrip - tip).
        Vec3 blade = direction(-side, tilt, yaw);
        Vec3 towardViewer = new Vec3(0, 0, 1);
        Vec3 face = towardViewer.subtract(blade.scale(blade.z));
        face = face.lengthSqr() < 1.0E-10 ? new Vec3(0, 1, 0) : face.normalize();
        face = rotate(face, blade, Math.toRadians(side * FACE_TILT_DEGREES));
        // Hand-space seed of the grip: right/left of the centre, a little below, in front.
        Vec3 seed = new Vec3(side * 1.05, -.30, -1.55);
        Vec3 grip = clip == null ? seed : screenPoint(clip, seed, side * .74, -.30);
        Pose setup = Pose.oriented(rest, grip, blade, face);
        Vec3 draw = setup.grip().subtract(setup.tip());
        draw = draw.lengthSqr() < 1.0E-8 ? new Vec3(side, 0, 0) : draw.normalize();

        double distance = 1.25 + rest.length();
        if (clip != null) {
            double edge = exitDistance(clip, setup, draw, side, 0);
            if (Double.isFinite(edge)) {
                distance = edge;
            }
        }
        if (!Double.isFinite(distance) || distance < 0) {
            distance = 1.25 + rest.length();
        }
        // Bounded: a projection that produced something absurd can never keep a pose alive forever.
        distance = Math.min(distance, 8);

        // Lower the sword until the whole rotating model is enclosed below the bottom screen edge.
        double drop = 2.7;
        if (clip != null) {
            ClipEdge bottom = new ClipEdge(-clip.m01() - clip.m03(), -clip.m11() - clip.m13(),
                    -clip.m21() - clip.m23(), -clip.m31() - clip.m33());
            Vec3 cleared = setup.grip().add(draw.scale(distance));
            double start = Math.min(bottom.at(cleared), bottom.at(rest.grip()));
            double slope = -bottom.y();
            if (slope > 1.0E-6) {
                double value = (.04 + rest.radius() * bottom.normalLength() - start) / slope;
                if (Double.isFinite(value) && value > 0) {
                    drop = Math.min(value, 8);
                }
            }
        }
        return new Cut(setup, draw, distance, drop);
    }

    /**
     * First-person hand pose. Coordinates are the camera space of the {@code RenderHandEvent} pose
     * stack (up {@code +Y}, forward {@code -Z}, right {@code +X}). The setup phase keeps the solved
     * main grip <em>exactly</em> continuous with the held pose, then the outward draw is a pure
     * rigid translation, then the recovery drops below the screen and rises back to the identity
     * idle without ever reversing the slash.
     *
     * @param rest   rest frame of the first-person context
     * @param motion motion snapshot
     * @param side   {@code +1} right, {@code -1} left
     * @param cut    solved cut, or {@code null} while no projection is available
     */
    public static Pose solveFirstPerson(Rest rest, Motion motion, int side, Cut cut) {
        Pose idle = Pose.idle(rest);
        Pose hold = firstPersonHold(rest, motion.aim(), side);
        float ready = motion.ready();
        Pose release = idle.blend(hold, ready);
        if (motion.stillHolding()) {
            return release;
        }
        float age = Math.max(0F, motion.slashAge());
        if (cut == null || age <= 0F) {
            return release;
        }
        if (age < FIRST_PERSON_SETUP_TICKS) {
            float t = ease(age / FIRST_PERSON_SETUP_TICKS);
            Pose turned = release.blend(cut.setup(), t);
            // Pin the main grip on its own interpolation: no jump of the hand at either end.
            return turned.at(release.grip().lerp(cut.setup().grip(), t));
        }
        if (age <= FIRST_PERSON_SLASH_TICKS) {
            return cut.sweep(age);
        }
        // Cross back below the screen before rising into the idle pose; never rewind the sweep.
        Vec3 down = new Vec3(0, -cut.drop(), 0);
        Pose cleared = cut.sweep(FIRST_PERSON_SLASH_TICKS);
        Pose belowEdge = cleared.moved(down);
        Pose belowIdle = idle.moved(down);
        if (age < LOWERED_TICK) {
            return cleared.blend(belowEdge, ease((age - FIRST_PERSON_SLASH_TICKS)
                    / (LOWERED_TICK - FIRST_PERSON_SLASH_TICKS)));
        }
        if (age < RISE_TICK) {
            return belowEdge.blend(belowIdle, ease((age - LOWERED_TICK) / (RISE_TICK - LOWERED_TICK)));
        }
        float t = Mth.clamp((age - RISE_TICK) / (FIRST_PERSON_SLASH_TICKS + RECOVER_TICKS - RISE_TICK), 0F, 1F);
        float rise = 1 - (1 - t) * (1 - t);
        return belowIdle.blend(idle, rise);
    }

    /** Raised first-person guard: blade up and slightly outward, flat turned to the view. */
    private static Pose firstPersonHold(Rest rest, Aim aim, int side) {
        Vec3 up = new Vec3(0, 1, 0);
        Vec3 right = new Vec3(1, 0, 0);
        Vec3 forward = new Vec3(0, 0, -1);
        Vec3 blade = up.scale(.84).add(right.scale(side * .30)).add(forward.scale(-.30)).normalize();
        blade = rotate(blade, forward, Math.toRadians(aim.tilt() * .55));
        blade = rotate(blade, up, Math.toRadians(aim.turn() * .30));
        Vec3 face = new Vec3(0, 0, 1).subtract(blade.scale(blade.z));
        face = face.lengthSqr() < 1.0E-10 ? new Vec3(0, 1, 0) : face.normalize();
        face = rotate(face, blade, Math.toRadians(side * FACE_TILT_DEGREES));
        Vec3 grip = rest.grip().add(up.scale(.03)).add(forward.scale(-.06)).add(right.scale(side * .03));
        return Pose.oriented(rest, grip, blade, face);
    }

    /** Shared 0..1 progress of the first-person outward draw. */
    public static float firstPersonSweep(float age) {
        return Mth.clamp((age - FIRST_PERSON_SETUP_TICKS)
                / (FIRST_PERSON_SLASH_TICKS - FIRST_PERSON_SETUP_TICKS), 0F, 1F);
    }

    /** Accelerating, never reversing position along a linear {@code 0..1} progress. */
    public static float position(float progress) {
        float t = Mth.clamp(progress, 0F, 1F);
        return t * t * (1.35F - .35F * t);
    }

    /**
     * How far the below-screen recovery has gone, {@code 1} = completely below the screen. Used by
     * the first-person support arm so it leaves the view together with the sword.
     */
    public static float supportBlend(float slashAge) {
        if (slashAge < 0) {
            return 1F;
        }
        if (slashAge < FIRST_PERSON_SETUP_TICKS) {
            return 1F;
        }
        return 1F - ease((slashAge - FIRST_PERSON_SETUP_TICKS)
                / (FIRST_PERSON_SLASH_TICKS + RECOVER_TICKS - FIRST_PERSON_SETUP_TICKS));
    }

    // ------------------------------------------------------------------ third person

    /**
     * Third-person sword pose in <strong>entity model space</strong> (up {@code -Y}, forward
     * {@code -Z}, the entity's right is {@code -X}, which is why {@code sx = -side}). The pose is
     * <em>not</em> fitted to the arms yet: {@link #fit} does that with the real shoulders, so the
     * arms themselves never move the sword behind the solver's back.
     *
     * @param rest   rest frame of the third-person context
     * @param motion motion snapshot
     * @param side   {@code +1} right main arm, {@code -1} left
     */
    public static Pose solveThirdPerson(Rest rest, Motion motion, int side) {
        Pose idle = Pose.idle(rest);
        Pose hold = thirdPersonHold(rest, motion.aim(), side);
        float weight = thirdPersonSupport(motion);
        if (motion.stillHolding()) {
            return idle.blend(hold, weight);
        }
        Pose swung = thirdPersonSwing(hold, side, thirdPersonSweep(motion.slashAge()));
        return idle.blend(swung, weight);
    }

    /** The support hand closes during the raise and only lets go during recovery. */
    public static float thirdPersonSupport(Motion motion) {
        if (motion.stillHolding()) {
            return motion.ready();
        }
        float age = motion.slashAge();
        if (age <= SLASH_TICKS) {
            return Mth.lerp(thirdPersonSweep(age), motion.ready(), 1F);
        }
        return 1F - ease((age - SLASH_TICKS) / RECOVER_TICKS);
    }

    private static Pose thirdPersonHold(Rest rest, Aim aim, int side) {
        double sx = -side;
        // LivingEntityRenderer flips model Y; the first-person camera-space basis cannot be reused here.
        Vec3 up = new Vec3(0, -1, 0);
        Vec3 forward = new Vec3(0, 0, -1);
        Vec3 sideAxis = new Vec3(sx, 0, 0);
        Vec3 blade = up.scale(.90).add(forward.scale(.36)).add(sideAxis.scale(.16)).normalize();
        blade = rotate(blade, forward, Math.toRadians(aim.tilt() * .40));
        blade = rotate(blade, up, Math.toRadians(aim.turn() * .25));
        Vec3 face = up.cross(blade);
        Vec3 grip = rest.grip().add(sideAxis.scale(.06)).add(up.scale(.12)).add(forward.scale(.10));
        return Pose.oriented(rest, grip, blade, face);
    }

    private static Pose thirdPersonSwing(Pose hold, int side, float sweep) {
        Vec3 up = new Vec3(0, -1, 0);
        Vec3 forward = new Vec3(0, 0, -1);
        Vec3 sideAxis = new Vec3(-side, 0, 0);
        // Lay the blade across the body, then sweep out toward the main hand.
        double angle = Math.toRadians(-55 + 110 * sweep);
        Vec3 cut = forward.scale(Math.cos(angle)).add(sideAxis.scale(Math.sin(angle))).add(up.scale(.16));
        Vec3 blade = hold.blade().lerp(cut, ease(sweep * 2.5F)).normalize();
        Vec3 grip = hold.grip()
                .add(sideAxis.scale(.12 * sweep))
                .add(forward.scale(.16 * sweep))
                .add(up.scale(-.06 * sweep));
        Vec3 face = up.cross(blade);
        return Pose.oriented(hold.rest(), grip, blade, face);
    }

    /** Shared 0..1 progress of the third-person outward draw. */
    public static float thirdPersonSweep(float age) {
        return ease(Mth.clamp(age / SLASH_TICKS, 0F, 1F));
    }

    /**
     * Moves the solved sword by translation only so the main grip sits on the main arm's reach
     * sphere. A free off hand additionally pulls the grip onto the circle both reach spheres share,
     * blended with the one-handed solution; if the spheres do not intersect the one-handed solution
     * is kept. The arms are never translated or stretched - only the sword moves.
     *
     * @param pose        solved sword pose in model space
     * @param mainShoulder  model-space origin of the main arm part
     * @param mainReach   length of the main arm's grip vector (unchanged vanilla arm length)
     * @param offShoulder model-space origin of the support arm part
     * @param offReach    length of the support arm's grip vector
     * @param twoHand     {@code true} when the off hand is free
     * @param blend       0..1 share of the two-handed solution
     * @return the same rotation, translated so both grips are reachable
     */
    public static Pose fit(Pose pose, Vec3 mainShoulder, double mainReach, Vec3 offShoulder, double offReach,
                           boolean twoHand, float blend) {
        if (!(mainReach > 1.0E-4) || !finite(mainShoulder)) {
            return pose;
        }
        Vec3 desired = pose.grip();
        Vec3 grip = onSphere(mainShoulder, desired, mainReach);
        if (twoHand && blend > .001F && offReach > 1.0E-4 && finite(offShoulder)) {
            Vec3 spacing = pose.offGrip().subtract(desired);
            Vec3 joined = twoHandGrip(mainShoulder, mainReach, offShoulder.subtract(spacing), offReach, desired);
            if (joined != null) {
                Vec3 one = grip.subtract(mainShoulder).normalize();
                Vec3 both = joined.subtract(mainShoulder).normalize();
                Vec3 direction = one.scale(1 - Mth.clamp(blend, 0F, 1F)).add(both.scale(Mth.clamp(blend, 0F, 1F)));
                if (direction.lengthSqr() < 1.0E-8) {
                    direction = one;
                }
                grip = mainShoulder.add(direction.normalize().scale(mainReach));
            }
        }
        return pose.at(grip);
    }

    private static Vec3 onSphere(Vec3 centre, Vec3 point, double radius) {
        Vec3 offset = point.subtract(centre);
        double length = offset.length();
        return centre.add(length < 1.0E-6 ? new Vec3(0, radius, 0) : offset.scale(radius / length));
    }

    /**
     * Grip point on the intersection circle of the two reach spheres, chosen on the side of the
     * desired point so the pose keeps facing the way it was solved.
     */
    private static Vec3 twoHandGrip(Vec3 mainShoulder, double mainReach, Vec3 offCentre, double offReach,
                                    Vec3 desired) {
        Vec3 axis = offCentre.subtract(mainShoulder);
        double distance = axis.length();
        if (distance < 1.0E-6) {
            return null;
        }
        double along = (mainReach * mainReach - offReach * offReach + distance * distance) / (2 * distance);
        double radiusSqr = mainReach * mainReach - along * along;
        if (radiusSqr < 0) {
            // The two reach spheres do not intersect: keep the single-hand solution.
            return null;
        }
        Vec3 unit = axis.scale(1 / distance);
        Vec3 centre = mainShoulder.add(unit.scale(along));
        Vec3 radial = desired.subtract(centre);
        radial = radial.subtract(unit.scale(radial.dot(unit)));
        if (radial.lengthSqr() < 1.0E-8) {
            Vec3 forward = new Vec3(0, 0, -1);
            radial = forward.subtract(unit.scale(forward.dot(unit)));
        }
        if (radial.lengthSqr() < 1.0E-8) {
            radial = new Vec3(1, 0, 0).subtract(unit.scale(unit.x));
        }
        if (radial.lengthSqr() < 1.0E-8) {
            return null;
        }
        return centre.add(radial.normalize().scale(Math.sqrt(radiusSqr)));
    }

    // ------------------------------------------------------------------ shared timing helpers

    /** Smooth, symmetric non-linear profile used everywhere in the action. */
    public static float ease(float amount) {
        float t = Mth.clamp(amount, 0F, 1F);
        return t * t * (3F - 2F * t);
    }

    /** Total ticks an accepted release stays visible in the given camera mode. */
    public static float releaseDuration(boolean firstPerson) {
        return (firstPerson ? FIRST_PERSON_SLASH_TICKS : SLASH_TICKS) + RECOVER_TICKS;
    }

    /** Longest visible release, used to bound the client animation state. */
    public static float releaseDuration() {
        return releaseDuration(false);
    }

    // ------------------------------------------------------------------ projection helpers

    /**
     * Places a hand-space point at a normalised device position while keeping its own depth.
     *
     * @param clip  projection &middot; modelview &middot; pose stack of the drawn hand frame
     * @param seed  fallback point, and the source of the depth that is kept
     * @param x     target NDC x
     * @param y     target NDC y
     */
    public static Vec3 screenPoint(Matrix4f clip, Vec3 seed, double x, double y) {
        if (clip == null) {
            return seed;
        }
        double a = clip.m00() - x * clip.m03();
        double b = clip.m10() - x * clip.m13();
        double c = clip.m01() - y * clip.m03();
        double d = clip.m11() - y * clip.m13();
        double det = a * d - b * c;
        if (Math.abs(det) < 1.0E-6) {
            return seed;
        }
        double u = -(clip.m20() - x * clip.m23()) * seed.z - (clip.m30() - x * clip.m33());
        double v = -(clip.m21() - y * clip.m23()) * seed.z - (clip.m31() - y * clip.m33());
        double px = (d * u - b * v) / det;
        double py = (a * v - c * u) / det;
        return Double.isFinite(px) && Double.isFinite(py) ? new Vec3(px, py, seed.z) : seed;
    }

    /**
     * Distance to translate along {@code draw} until the whole model has left one clip edge.
     *
     * @param clip  clip matrix of the drawn hand frame
     * @param setup pose at the start of the draw
     * @param draw  unit translation direction
     * @param x     edge normal x of the clip plane ({@code +1} right, {@code -1} left, {@code 0} unused)
     * @param y     edge normal y of the clip plane ({@code +1} top, {@code -1} bottom, {@code 0} unused)
     */
    public static double exitDistance(Matrix4f clip, Pose setup, Vec3 draw, int x, int y) {
        if (clip == null) {
            return Double.POSITIVE_INFINITY;
        }
        ClipEdge edge = new ClipEdge(x * clip.m00() + y * clip.m01() - clip.m03(),
                x * clip.m10() + y * clip.m11() - clip.m13(),
                x * clip.m20() + y * clip.m21() - clip.m23(),
                x * clip.m30() + y * clip.m31() - clip.m33());
        double slope = edge.along(draw);
        if (slope <= 1.0E-6) {
            return Double.POSITIVE_INFINITY;
        }
        double start = Math.min(edge.at(setup.tip()), edge.at(setup.butt()));
        // The longitudinal extremes are the tip and the pommel; only the transverse radius of the
        // model has to be paid on top, so the whole sword - not just its axis - leaves the edge.
        double padding = setup.rest().transverse() * edge.normalLength();
        return Math.max(0, (.05 + padding - start) / slope);
    }

    /**
     * Signed distance to one {@code x/w = 1} or {@code y/w = 1} clip plane: positive means outside.
     */
    public record ClipEdge(double x, double y, double z, double w) {
        public double along(Vec3 direction) {
            return x * direction.x + y * direction.y + z * direction.z;
        }

        public double at(Vec3 point) {
            return along(point) + w;
        }

        public double normalLength() {
            return Math.sqrt(x * x + y * y + z * z);
        }
    }

    // ------------------------------------------------------------------ small math helpers

    /** Camera-space direction for a side, a pitch in degrees and a yaw in degrees from forward. */
    private static Vec3 direction(int side, double tiltDegrees, double yawDegrees) {
        double roll = Math.toRadians(tiltDegrees);
        double yaw = Math.toRadians(yawDegrees);
        return new Vec3(side * Math.cos(roll) * Math.sin(yaw), Math.sin(roll) * Math.sin(yaw), -Math.cos(yaw));
    }

    private static Vec3 rotate(Vec3 vector, Vec3 axis, double radians) {
        Vec3 unit = axis.normalize();
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return vector.scale(cos).add(unit.cross(vector).scale(sin))
                .add(unit.scale(unit.dot(vector) * (1 - cos)));
    }

    private static Vec3 normalized(Vec3 value, Vec3 fallback) {
        return value.lengthSqr() < 1.0E-10 ? fallback : value.normalize();
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    private static Vector3f vector(Vec3 value) {
        return new Vector3f((float) value.x, (float) value.y, (float) value.z);
    }
}
