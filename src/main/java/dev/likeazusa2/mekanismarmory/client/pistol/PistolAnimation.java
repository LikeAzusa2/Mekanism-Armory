package dev.likeazusa2.mekanismarmory.client.pistol;

import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Positions in the original Blockbench coordinate frame, in blocks. */
record PistolAnimation(float side, float scan, float kick, float tilt, float reach, float pull,
                       boolean reloading, boolean showBase, int rounds, int lights, float carry, float feed, int count) {
    static Vector3f grip() { return new Vector3f(0, -2.25F, 2.86F).div(16); }

    static PistolAnimation sample(Player player, float partial) {
        ItemStack stack = player.getMainHandItem();
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        PistolClient.View view = PistolClient.view(player);
        int rounds = PistolState.rounds(stack);
        boolean loaded = stack.has(PistolState.LOADED);
        if (view == null) return new PistolAnimation(side, 0, 0, 0, 0, 0, false, loaded, rounds, 0, 0, -1, 0);
        var state = view.state();
        float age = state.elapsed() + view.elapsed(partial);
        float total = state.duration();
        if (state.loading() == LoadingKind.NONE || age >= total) {
            return new PistolAnimation(side, view.scan(partial), view.kick(partial), 0, 0, 0, false, loaded, rounds, state.lights(), 0, -1, 0);
        }
        return reload(side, age, total, state.loading(), state.planned(), loaded, rounds);
    }

    // Feed a short stream of P01s. Adjacent pulses overlap, but a third never appears.
    private static final float FLIGHT = 2F;

    static PistolAnimation reload(float side, float age, float total, LoadingKind kind, int planned, boolean loaded, int rounds) {
        boolean filling = kind != LoadingKind.SWAP;
        float out = switch (kind) {
            case LOOSE -> Math.min(6.5F, 4.25F + .25F * planned);
            case FILL_SWAP -> 9F;
            default -> 7.5F;
        };
        float in = Math.min(out, 7.5F);
        float remaining = total - age;
        float edge = Math.min(age, remaining);
        float tilt = ease(edge / Math.min(4.6F, out));
        float reach = ease(edge / Math.min(4.2F, out));
        // A spare comes up in the free hand. Do not pop it into view halfway through the action.
        float carry = loaded ? 0 : 1 - ease(age / out);
        float pull = loaded ? travel(age, out) : 1;
        pull *= travel(remaining, in);
        int shown = rounds;
        float feed = -1;
        int count = 0;
        if (filling && planned > 0) {
            count = planned;
            // One continuous hold. The last pulse seats before the hand starts returning.
            float span = Math.max(1, total - in - out);
            feed = Mth.clamp((age - out) / span, 0, 1) * (count - 1 + FLIGHT);
            int seated = seated(feed);
            shown = (kind == LoadingKind.LOOSE ? rounds : 0) + seated;
        } else if (age >= total * .5F || !loaded) {
            shown = planned;
        }
        return new PistolAnimation(side, 0, 0, tilt, reach, pull, true, true,
              Math.min(shown, PistolState.CAPACITY), 0, carry, feed, count);
    }

    private static float travel(float time, float duration) {
        float contact = Math.min(3F, duration * .4F);
        return ease((time - contact) / (duration - contact));
    }

    static int seated(float feed) {
        return Math.max(0, Mth.floor(feed - FLIGHT) + 1);
    }

    float flight(int index) {
        return (feed - index) / FLIGHT;
    }

    // Model-local motion from the free-hand side to the top face of the SP01 magazine.
    Matrix4f pulseTransform(float t) {
        float approach = ease(t / .71F);
        float seat = ease((t - .67F) / .33F);
        float size = (.43F - .11F * ease((t - .5F) / .28F)) * ease(t / .22F);
        // Turn the model's -Z tip down before the tail clears the rim.
        return new Matrix4f().translation(-side * .34F * (1 - approach),
                    (-.74F + 1.98F * approach - 2.55F * seat) / 16, (2.13F + .65F * (1 - approach)) / 16)
              .rotateZ(side * 2.12F * (1 - ease((t - .18F) / .52F))).rotateX(-Mth.HALF_PI).scale(size);
    }

    private static float ease(float x) {
        float v = Mth.clamp(x, 0, 1);
        return v * v * (3 - 2 * v);
    }

    Matrix4f firstPerson(float draw) {
        var offset = WeaponMuzzle.pistolOffset(side, scan);
        return new Matrix4f().translation((float) offset.x - side * tilt * .109F, (float) offset.y + tilt * .257F - draw * draw * .44F,
                    (float) offset.z - .285F * tilt + kick * .036F + draw * .05F)
              .rotateY(side * (.105F - .054F * scan + .516F * tilt))
              .rotateZ(side * (-.045F - .94F * tilt + draw * .47F))
              .rotateX(kick * .115F + tilt * .116F - draw * .6F).scale(WeaponMuzzle.PISTOL_SCALE);
    }

    Vector3f magazineOffset(boolean firstPerson) {
        float distance = firstPerson ? .565F : .405F;
        // Move the detached magazine in front of the near forearm in a side view.
        float forward = firstPerson ? 0 : .345F * ease((pull - .46F) / .54F);
        return new Vector3f(-side * .182F * pull * pull, -distance * pull - (firstPerson ? 1.25F : .18F) * carry,
              .074F * pull - forward);
    }

    Vector3f support(boolean firstPerson) {
        return new Vector3f(-side * .025F, (firstPerson ? -6.11F : -5.57F) / 16, 3.62F / 16)
              .add(magazineOffset(firstPerson));
    }
}
