package dev.likeazusa2.mekanismarmory.client.omega;

import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Piece;
import mekanism.client.render.armor.ICustomArmor;
import mekanism.client.render.armor.ISpecialGear;
import org.jetbrains.annotations.NotNull;

/**
 * Native client extension of one Meka-Omega armor piece.
 *
 * <p>Implements {@link ISpecialGear} so the native {@code MekanismArmorLayer} treats the Omega pieces exactly like native MekaSuit
 * armor: the layer asks {@link #gearModel()} for the {@link ICustomArmor} and renders it in place of the vanilla armor model.
 * There is no custom item renderer, hand transform or BEWLR here; the item model JSONs handle the inventory icon and the native
 * armor layer handles the worn model.
 *
 * <p>The native {@code RenderTickHandler#renderArm} casts the {@code gearModel()} of every {@code ItemMekaSuitArmor} chest to the
 * native {@code MekaSuitArmor}. An Omega chest deliberately is not one, so {@link OmegaArmRenderEvents} cancels the first-person
 * {@code RenderArmEvent} for Omega chests at the highest priority and draws the Omega arm itself; the native cast is never reached
 * and this extension is never cast to a native renderer.
 */
public final class OmegaClientExtensions implements ISpecialGear {

    private final Piece piece;
    private final OmegaArmorRenderer renderer;

    private OmegaClientExtensions(Piece piece) {
        this.piece = piece;
        this.renderer = new OmegaArmorRenderer(piece);
    }

    /** {@return the extension for a piece}. */
    public static OmegaClientExtensions of(Piece piece) {
        return switch (piece) {
            case HELMET -> Holder.HELMET;
            case BODYARMOR -> Holder.BODYARMOR;
            case LEGGINGS -> Holder.LEGGINGS;
            case BOOTS -> Holder.BOOTS;
        };
    }

    public Piece piece() {
        return piece;
    }

    /** {@return the Omega renderer that also owns the first-person arm path}. */
    public OmegaArmorRenderer renderer() {
        return renderer;
    }

    @NotNull
    @Override
    public ICustomArmor gearModel() {
        return renderer;
    }

    /** Eagerly built singletons so registration never allocates per call. */
    private static final class Holder {
        private static final OmegaClientExtensions HELMET = new OmegaClientExtensions(Piece.HELMET);
        private static final OmegaClientExtensions BODYARMOR = new OmegaClientExtensions(Piece.BODYARMOR);
        private static final OmegaClientExtensions LEGGINGS = new OmegaClientExtensions(Piece.LEGGINGS);
        private static final OmegaClientExtensions BOOTS = new OmegaClientExtensions(Piece.BOOTS);
    }
}
