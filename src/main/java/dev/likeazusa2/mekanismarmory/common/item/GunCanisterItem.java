package dev.likeazusa2.mekanismarmory.common.item;

import java.util.List;
import mekanism.api.Action;
import mekanism.api.annotations.NothingNullByDefault;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.chemical.attribute.ChemicalAttributeValidator;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.registries.MekanismChemicals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * A single-use canister that stores one native Mekanism chemical for the Meka-Rifle.
 *
 * <p>There are two kinds, exposed through {@link #kind()}: {@link Kind#RADIATION} accepts only
 * {@code mekanism:spent_nuclear_waste} and {@link Kind#ACID} accepts only {@code mekanism:sulfuric_acid}. Each kind holds up to
 * {@value #CAPACITY} mB. The stored chemical lives in the native attached chemical component, so every stack keeps its own
 * independent, persisted material and the canister supports ordinary native chemical automation through the item chemical
 * capability.
 *
 * <h2>Radioactivity</h2>
 * Spent nuclear waste is radioactive, and the default native attribute validator rejects chemicals that need validation, so a
 * plain tank would refuse to store it. This canister therefore uses a narrow validator that allows exactly the one accepted
 * waste chemical and otherwise defers to the native default; it never broadly allows every radioactive chemical.
 *
 * <h2>Filling</h2>
 * Sneak-using the canister on a block pulls the accepted chemical out of that block's chemical handler on the actual clicked
 * face. The transfer is authoritative on the server and only runs on the main hand. It is first simulated on both sides
 * (extraction from the block and insertion into the canister), and only the amount that both accept is then executed against
 * the current containers; a full canister or a block holding the wrong chemical transfers nothing and extracts nothing.
 */
@NothingNullByDefault
public class GunCanisterItem extends Item {

    /**
     * Capacity of every canister in mB.
     */
    public static final long CAPACITY = 16_000L;

    private final Kind kind;

    /**
     * Creates a canister of the given kind.
     *
     * @param properties item properties
     * @param kind       canister kind, radiation or acid
     */
    public GunCanisterItem(Properties properties, Kind kind) {
        super(properties.stacksTo(1));
        this.kind = kind;
    }

    /**
     * {@return the kind of this canister}
     */
    public Kind kind() {
        return kind;
    }

    /**
     * {@return the capacity of this canister in mB}
     */
    public long capacity() {
        return CAPACITY;
    }

    /**
     * {@return the exact chemical this canister accepts}
     */
    public Holder<mekanism.api.chemical.Chemical> acceptedChemical() {
        return kind.chemical();
    }

    /**
     * {@return the narrow attribute validator of this canister}
     *
     * <p>It allows exactly the one accepted chemical even when that chemical is radioactive (spent nuclear waste is), and
     * otherwise defers to the native default so no other validating chemical is ever accepted.
     */
    public ChemicalAttributeValidator attributeValidator() {
        Holder<mekanism.api.chemical.Chemical> accepted = acceptedChemical();
        return new ChemicalAttributeValidator() {
            @Override
            @SuppressWarnings("removal")
            public boolean validate(mekanism.api.chemical.attribute.ChemicalAttribute attribute) {
                return ChemicalAttributeValidator.DEFAULT.validate(attribute);
            }

            @Override
            public boolean process(mekanism.api.chemical.Chemical chemical) {
                if (chemical == accepted.value()) {
                    return true;
                }
                return ChemicalAttributeValidator.DEFAULT.process(chemical);
            }
        };
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null || context.getHand() != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        ItemStack canister = context.getItemInHand();
        if (!(canister.getItem() instanceof GunCanisterItem)) {
            return InteractionResult.PASS;
        }
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            //The server performs the authoritative transfer; the client reports a successful interaction only when a fill is
            // actually plausible, so the arm swing and the block interaction match what the server will do.
            return isFillPlausible(level, context, canister) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        IChemicalHandler source = level.getCapability(Capabilities.CHEMICAL.block(), context.getClickedPos(),
              context.getClickedFace());
        if (source == null) {
            return InteractionResult.PASS;
        }
        IChemicalHandler target = canister.getCapability(Capabilities.CHEMICAL.item());
        if (target == null) {
            return InteractionResult.PASS;
        }
        return fillFrom(source, target) ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    /**
     * {@return whether the clicked block face and the canister could at least in principle exchange the accepted chemical}
     *
     * <p>Client-side plausibility check only: it reports an interaction, it never transfers anything. The server validates and
     * executes the real transfer.
     *
     * @param level    client level
     * @param context  use context
     * @param canister canister stack
     */
    private boolean isFillPlausible(Level level, UseOnContext context, ItemStack canister) {
        if (level.getCapability(Capabilities.CHEMICAL.block(), context.getClickedPos(), context.getClickedFace()) == null) {
            return false;
        }
        IChemicalHandler target = canister.getCapability(Capabilities.CHEMICAL.item());
        return target != null && neededCapacity(target) > 0;
    }

    /**
     * Transfers the accepted chemical from the source handler into the canister handler, simulating both sides first.
     *
     * <p>Only the amount that both the current source tank and the current canister tank accept is executed, and the execution
     * reads the live containers again rather than a snapshot. Because the request is already capped by the simulated and the
     * executed extraction, and the canister's own tank capacity is the only limit on insertion, the executed insertion takes
     * everything; the container is never left holding a phantom copy of anything.
     *
     * @param source block chemical handler on the clicked face
     * @param target canister item chemical handler
     *
     * @return whether any chemical was actually transferred
     */
    private boolean fillFrom(IChemicalHandler source, IChemicalHandler target) {
        Holder<mekanism.api.chemical.Chemical> accepted = acceptedChemical();
        for (int tank = 0; tank < source.getChemicalTanks(); tank++) {
            ChemicalStack stored = source.getChemicalInTank(tank);
            if (stored.isEmpty() || stored.getChemical() != accepted.value()) {
                continue;
            }
            long needed = neededCapacity(target);
            if (needed <= 0) {
                //The canister is full; do not extract anything.
                return false;
            }
            long request = Math.min(needed, stored.getAmount());
            ChemicalStack simulatedExtract = source.extractChemical(tank, request, Action.SIMULATE);
            if (simulatedExtract.isEmpty()) {
                continue;
            }
            ChemicalStack simulatedInsert = target.insertChemical(simulatedExtract, Action.SIMULATE);
            long acceptedAmount = simulatedExtract.getAmount() - simulatedInsert.getAmount();
            if (acceptedAmount <= 0) {
                continue;
            }
            //Execute against the exact current containers, never a snapshot: extract exactly what we will insert.
            ChemicalStack extracted = source.extractChemical(tank, acceptedAmount, Action.EXECUTE);
            if (extracted.isEmpty()) {
                continue;
            }
            ChemicalStack remainder = target.insertChemical(extracted, Action.EXECUTE);
            return remainder.getAmount() < extracted.getAmount();
        }
        return false;
    }

    /**
     * {@return the free capacity of the canister handler in mB, using the current stored chemical}
     *
     * @param target canister item chemical handler
     */
    private static long neededCapacity(IChemicalHandler target) {
        long needed = 0;
        for (int tank = 0; tank < target.getChemicalTanks(); tank++) {
            long capacity = target.getChemicalTankCapacity(tank);
            long stored = target.getChemicalInTank(tank).getAmount();
            needed += Math.max(0, capacity - stored);
        }
        return needed;
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @NotNull Item.TooltipContext context, @NotNull List<Component> tooltip,
          @NotNull TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        IChemicalHandler handler = stack.getCapability(Capabilities.CHEMICAL.item());
        ChemicalStack stored = ChemicalStack.EMPTY;
        if (handler != null && handler.getChemicalTanks() > 0) {
            stored = handler.getChemicalInTank(0);
        }
        tooltip.add(Component.translatable("tooltip.mekanismarmory.canister_fill").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal(stored.isEmpty() ? "0 / " + CAPACITY + " mB" : stored.getAmount() + " / " + CAPACITY + " mB")
              .withStyle(ChatFormatting.AQUA));
    }

    @Override
    public boolean isBarVisible(@NotNull ItemStack stack) {
        IChemicalHandler handler = stack.getCapability(Capabilities.CHEMICAL.item());
        return handler != null && handler.getChemicalTanks() > 0 && !handler.getChemicalInTank(0).isEmpty();
    }

    @Override
    public int getBarWidth(@NotNull ItemStack stack) {
        IChemicalHandler handler = stack.getCapability(Capabilities.CHEMICAL.item());
        if (handler == null || handler.getChemicalTanks() == 0) {
            return 0;
        }
        return Math.round(13.0F * handler.getChemicalInTank(0).getAmount() / CAPACITY);
    }

    @Override
    public int getBarColor(@NotNull ItemStack stack) {
        return kind == Kind.RADIATION ? 0x4CD964 : 0xF5C518;
    }

    /**
     * The two canister kinds and the exact chemical each accepts.
     */
    public enum Kind {
        RADIATION(MekanismChemicals.SPENT_NUCLEAR_WASTE),
        ACID(MekanismChemicals.SULFURIC_ACID);

        private final Holder<mekanism.api.chemical.Chemical> chemical;

        Kind(Holder<mekanism.api.chemical.Chemical> chemical) {
            this.chemical = chemical;
        }

        /**
         * {@return the exact chemical this kind accepts}
         */
        public Holder<mekanism.api.chemical.Chemical> chemical() {
            return chemical;
        }

        /**
         * {@return the capacity in mB of a canister of this kind}
         */
        public long capacity() {
            return CAPACITY;
        }
    }
}
