package dev.likeazusa2.mekanismarmory.common.omega;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * Persisted shield state of the Omega singularity core.
 *
 * <p>Two independent pools are stored on the chest piece: the module pool (fed by the Event Horizon Unit, capacity
 * {@code 500/1000/2000} by installed count and selection) and the core pool (only present on an exact worn full set, capacity
 * {@code 1000}). Both start at zero and are only ever filled by the paid regeneration of the defense pipeline,
 * {@code recoveryDelay} is the number of server ticks left before regeneration may resume.
 *
 * <h2>Strict values</h2>
 * Every value is a <b>finite, non-negative</b> number of points, or a non-negative tick count. A {@code NaN}, an infinity, a
 * negative balance or a negative delay is rejected by both codecs instead of being silently clamped into a plausible value: a
 * corrupt persisted component must surface as an error, never as fabricated shield points.
 *
 * @param module        module shield pool balance in points
 * @param core          core shield pool balance in points
 * @param recoveryDelay remaining regeneration delay in ticks
 */
public record OmegaShieldState(double module, double core, int recoveryDelay) {

    /** Empty state: both pools zero and no delay. */
    public static final OmegaShieldState EMPTY = new OmegaShieldState(0.0D, 0.0D, 0);

    /** Persisted codec; rejects non-finite and negative balances and a negative delay. */
    public static final Codec<OmegaShieldState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
          finiteBalance("module").fieldOf("module").forGetter(OmegaShieldState::module),
          finiteBalance("core").fieldOf("core").forGetter(OmegaShieldState::core),
          Codec.intRange(0, Integer.MAX_VALUE).fieldOf("recovery_delay").forGetter(OmegaShieldState::recoveryDelay)
    ).apply(instance, OmegaShieldState::create));

    private static Codec<Double> finiteBalance(String name) {
        return Codec.DOUBLE.validate(value -> Double.isFinite(value) && value >= 0
              ? DataResult.success(value) : DataResult.error(() -> "Invalid Omega shield " + name + " balance: " + value));
    }

    /**
     * Network codec mirroring the persisted fields.
     *
     * <p>The raw doubles are decoded first and validated through the same factory, because {@code ByteBufCodecs.DOUBLE} accepts
     * a {@code NaN} or an infinity bit pattern and would otherwise install an unusable component on the client.
     */
    public static final StreamCodec<ByteBuf, OmegaShieldState> STREAM_CODEC = StreamCodec.of(
          (buffer, state) -> {
              ByteBufCodecs.DOUBLE.encode(buffer, state.module());
              ByteBufCodecs.DOUBLE.encode(buffer, state.core());
              ByteBufCodecs.VAR_INT.encode(buffer, state.recoveryDelay());
          },
          buffer -> {
              double module = ByteBufCodecs.DOUBLE.decode(buffer);
              double core = ByteBufCodecs.DOUBLE.decode(buffer);
              int delay = ByteBufCodecs.VAR_INT.decode(buffer);
              try {
                  return create(module, core, delay);
              } catch (IllegalArgumentException invalid) {
                  throw new DecoderException(invalid.getMessage(), invalid);
              }
          });

    /** Checks the canonical values through the same strict rule both codecs use. */
    public OmegaShieldState {
        requireFiniteNonNegative("module", module);
        requireFiniteNonNegative("core", core);
        if (recoveryDelay < 0) {
            throw new IllegalArgumentException("Negative Omega shield recovery delay: " + recoveryDelay);
        }
    }

    /**
     * Validating factory shared by both codecs.
     *
     * @throws IllegalArgumentException if a balance is negative or not finite, or the delay is negative
     */
    private static OmegaShieldState create(double module, double core, int recoveryDelay) {
        return new OmegaShieldState(module, core, recoveryDelay);
    }

    /** {@return a copy with the given module balance}. */
    public OmegaShieldState withModule(double value) {
        return new OmegaShieldState(value, core, recoveryDelay);
    }

    /** {@return a copy with the given core balance}. */
    public OmegaShieldState withCore(double value) {
        return new OmegaShieldState(module, value, recoveryDelay);
    }

    /** {@return a copy with the given recovery delay}. */
    public OmegaShieldState withRecoveryDelay(int value) {
        return new OmegaShieldState(module, core, value);
    }

    private static void requireFiniteNonNegative(String name, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite Omega shield " + name + " balance: " + value);
        }
        if (value < 0.0D) {
            throw new IllegalArgumentException("Negative Omega shield " + name + " balance: " + value);
        }
    }

    /** {@return whether this state carries no real balance and no delay}. */
    public boolean isEmpty() {
        return this.equals(EMPTY);
    }

    /** {@return this state clamped to the given capacities, never raising a balance}. */
    public OmegaShieldState clampedTo(double moduleCapacity, double coreCapacity) {
        double m = Math.min(module, Math.max(0.0D, moduleCapacity));
        double c = Math.min(core, Math.max(0.0D, coreCapacity));
        if (m == module && c == core) {
            return this;
        }
        return new OmegaShieldState(m, c, recoveryDelay);
    }
}
