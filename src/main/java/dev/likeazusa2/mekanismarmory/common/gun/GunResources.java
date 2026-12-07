package dev.likeazusa2.mekanismarmory.common.gun;

/**
 * Resource-slot layout and translation keys of the Meka-Rifle.
 *
 * <p>The rifle keeps three independent loaded items in its native item container: a magazine in slot
 * {@link #MAGAZINE}, a radiation canister in slot {@link #RADIATION_CANISTER} and an acid canister in slot
 * {@link #ACID_CANISTER}. A firing mode is always served by exactly one of those slots: the three kinetic modes by the
 * magazine, the radiation beam by the radiation canister and the acid spray by the acid canister; the built-in laser needs no
 * loaded item at all. The numbers themselves live in the foundation {@code GunState} (slots) and item classes (capacity,
 * accepted type); this class only names the slots for the combat pipeline and publishes the six authoritative failure keys of
 * {@code GunNetwork#sendFailure}.
 *
 * @deprecated the runtime transaction helpers of this class were folded into the concrete production paths
 * ({@code GunActions}, {@code GunShotSpec}); the slot indices and failure keys are still the single place the combat code
 * refers to.
 */
@Deprecated
public final class GunResources {

    /**
     * Loaded magazine slot.
     */
    public static final int MAGAZINE = 0;

    /**
     * Loaded radiation canister slot.
     */
    public static final int RADIATION_CANISTER = 1;

    /**
     * Loaded acid canister slot.
     */
    public static final int ACID_CANISTER = 2;

    /**
     * The weapon has not enough energy for one shot.
     */
    public static final String FAILURE_NO_ENERGY = "message.mekanismarmory.gun.no_energy";

    /**
     * The kinetic mode needs a compatible, non-empty magazine.
     */
    public static final String FAILURE_NO_AMMO = "message.mekanismarmory.gun.no_ammo";

    /**
     * The canister mode needs the correct, non-empty canister.
     */
    public static final String FAILURE_NO_CANISTER = "message.mekanismarmory.gun.no_canister";

    /**
     * A reload found no compatible replacement with a positive amount.
     */
    public static final String FAILURE_NO_REPLACEMENT = "message.mekanismarmory.gun.no_replacement";

    /**
     * The rifle is currently reloading and cannot fire.
     */
    public static final String FAILURE_RELOADING = "message.mekanismarmory.gun.reloading";

    /**
     * The selected firing unit is missing, disabled or selected to zero.
     */
    public static final String FAILURE_DISABLED = "message.mekanismarmory.gun.disabled";

    private GunResources() {
    }

    /**
     * {@return the loaded slot that serves the given firing mode, or {@code -1} for the built-in laser which loads nothing}.
     *
     * @param mode firing mode
     */
    public static int slotFor(GunMode mode) {
        if (mode == null) {
            return -1;
        }
        return switch (mode) {
            case LASER -> -1;
            case NORMAL, ARMOR_PIERCING, EXPLOSIVE -> MAGAZINE;
            case RADIATION -> RADIATION_CANISTER;
            case ACID -> ACID_CANISTER;
        };
    }

    /**
     * {@return whether the given mode is served by a canister instead of the magazine}.
     *
     * @param mode firing mode
     */
    public static boolean usesCanister(GunMode mode) {
        return mode == GunMode.RADIATION || mode == GunMode.ACID;
    }

    /**
     * {@return whether the given mode consumes a magazine round}.
     *
     * @param mode firing mode
     */
    public static boolean usesMagazine(GunMode mode) {
        return mode == GunMode.NORMAL || mode == GunMode.ARMOR_PIERCING || mode == GunMode.EXPLOSIVE;
    }

    /**
     * {@return the failure key to report when one shot of the given mode could not be paid}.
     *
     * @param mode firing mode
     */
    public static String missingResourceFailure(GunMode mode) {
        return usesCanister(mode) ? FAILURE_NO_CANISTER : usesMagazine(mode) ? FAILURE_NO_AMMO : FAILURE_NO_ENERGY;
    }
}
