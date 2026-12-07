package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunModules;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import java.util.List;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.radial.RadialData;
import mekanism.api.radial.mode.IRadialMode;
import mekanism.common.content.gear.IModuleContainerItem;
import mekanism.common.item.ItemEnergized;
import mekanism.common.lib.radial.IRadialModeItem;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The Meka-Rifle: a main-hand, module-driven energy weapon.
 *
 * <p>The rifle is a native module container ({@link IModuleContainerItem}) and a native mode/radial item
 * ({@link IRadialModeItem}). Its firing mode is the native {@link GunMode} stored in the
 * {@link ArmoryGunData#GUN_MODE gun_mode} component; the native radial menu and the native mode cycle only offer the modes
 * that {@link GunModules#availableModes(ItemStack)} currently reports, and any stored mode that is no longer available
 * resolves to {@link GunMode#LASER}. The whole mode selection travels over the native Mekanism mode network, never a custom
 * packet.
 *
 * <h2>Use</h2>
 * Right use only starts a long native item use for aiming down sights (ADS): the animation is the two-hand bow/crossbow hold
 * and the use duration is effectively unbounded. There is deliberately no fire callback here; firing, reloading and the
 * actual shot are driven by the combat pipeline through left click, so the ADS use never blocks the left-click fire.
 */
public class MekaRifleItem extends ItemEnergized implements IModuleContainerItem, IRadialModeItem<GunMode> {

    /**
     * Native use duration of the ADS hold. Only the hold time is bounded; the aim is ended by stopping the use.
     */
    public static final int ADS_USE_DURATION = 72_000;

    /**
     * Stable identifier of the rifle radial data.
     */
    private static final ResourceLocation RADIAL_ID = MekanismArmory.id("meka_rifle_mode");

    public MekaRifleItem(Properties properties) {
        super(IModuleHelper.INSTANCE.applyModuleContainerProperties(properties.stacksTo(1).rarity(Rarity.EPIC).setNoRepair()));
    }

    // ---- Native mode item ----

    @Override
    public DataComponentType<GunMode> getModeDataType() {
        return ArmoryGunData.GUN_MODE.get();
    }

    @Override
    public GunMode getDefaultMode() {
        return GunMode.LASER;
    }

    /**
     * {@return the effective firing mode, resolving any unavailable or invalid stored mode to {@link GunMode#LASER}}
     *
     * <p>The resolution lives in {@link GunState#getMode(ItemStack)} so that every common consumer, and not only this native
     * item accessor, sees the same effective mode.
     *
     * @param stack rifle stack
     */
    @Override
    public GunMode getMode(ItemStack stack) {
        return GunState.getMode(stack);
    }

    /**
     * Stores the given mode when it is currently available, otherwise stores {@link GunMode#LASER}.
     *
     * @param stack  rifle stack
     * @param player player changing the mode
     * @param mode   requested mode
     */
    @Override
    public void setMode(ItemStack stack, Player player, GunMode mode) {
        GunState.setMode(stack, mode != null && GunModules.isModeAvailable(stack, mode) ? mode : GunMode.LASER);
    }

    /**
     * Cycles the firing mode by the given shift over the currently available modes.
     *
     * @param player        player changing the mode
     * @param stack         rifle stack
     * @param shift         signed number of steps to move through the available modes
     * @param displayChange whether to display the change
     */
    @Override
    public void changeMode(@NotNull Player player, @NotNull ItemStack stack, int shift, DisplayChange displayChange) {
        List<GunMode> modes = GunModules.availableModes(stack);
        if (modes.isEmpty()) {
            return;
        }
        GunMode current = getMode(stack);
        int index = modes.indexOf(current);
        if (index < 0) {
            index = 0;
        }
        int size = modes.size();
        int next = Math.floorMod(index + shift, size);
        GunMode selected = modes.get(next);
        if (selected != current) {
            GunState.setMode(stack, selected);
            displayChange.sendMessage(player, selected, GunMode::getTextComponent);
        }
    }

    @NotNull
    @Override
    public Component getScrollTextComponent(@NotNull ItemStack stack) {
        return getMode(stack).getTextComponent();
    }

    // ---- Native radial item ----

    @NotNull
    @Override
    public RadialData<GunMode> getRadialData(ItemStack stack) {
        return new RifleRadialData(RADIAL_ID, stack);
    }

    /**
     * {@return the given radial data's currently selected mode, or {@code null} when the radial data is not this rifle's}
     *
     * <p>The native radial menu and the native radial mode packet both go through this generic accessor rather than through
     * {@link #getMode(ItemStack)}. The interface default compares the radial data by identity with
     * {@link #getRadialData(ItemStack)}, which cannot match because the radial data is created per call; this override
     * therefore validates the radial data by its stable {@link RadialData#getIdentifier() identifier} and its mode type
     * instead. The reported mode is always resolved through {@link #getMode(ItemStack)}, so an unavailable selection shows as
     * {@link GunMode#LASER} exactly like the rest of the rifle.
     *
     * @param stack      rifle stack
     * @param radialData radial data the caller is querying
     */
    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public <M extends IRadialMode> M getMode(ItemStack stack, RadialData<M> radialData) {
        if (!isRifleRadialData(stack, radialData)) {
            return null;
        }
        return (M) getMode(stack);
    }

    /**
     * Stores a mode selected through the native radial menu.
     *
     * <p>Only a {@link GunMode} that is currently available is accepted; anything else resolves to {@link GunMode#LASER},
     * matching {@link #setMode(ItemStack, Player, GunMode)}. Selection travels over the native Mekanism radial mode packet,
     * never a custom packet.
     *
     * @param stack      rifle stack
     * @param player     player changing the mode
     * @param radialData radial data the caller selected from
     * @param mode       selected mode
     */
    @Override
    public <M extends IRadialMode> void setMode(ItemStack stack, Player player, RadialData<M> radialData, M mode) {
        if (!isRifleRadialData(stack, radialData) || !(mode instanceof GunMode gunMode)) {
            return;
        }
        setMode(stack, player, gunMode);
    }

    /**
     * {@return whether the radial data belongs to this rifle's mode radial}
     *
     * <p>{@link #getRadialData(ItemStack)} builds a fresh radial data per call, so the interface's identity comparison can
     * never succeed. The stable {@link RadialData#getIdentifier() identifier} identifies the rifle radial instead, and the
     * mode type is verified through {@link RadialData#getModes()}, which is read from the given stack on every call; no stack
     * data is cached here.
     *
     * @param stack      rifle stack
     * @param radialData radial data to test
     */
    private static boolean isRifleRadialData(ItemStack stack, @Nullable RadialData<?> radialData) {
        if (radialData == null || !RADIAL_ID.equals(radialData.getIdentifier())) {
            return false;
        }
        if (!(stack.getItem() instanceof MekaRifleItem)) {
            return false;
        }
        List<?> modes = radialData.getModes();
        return modes.isEmpty() || modes.get(0) instanceof GunMode;
    }

    // ---- ADS use ----

    @Override
    public boolean supportsSlotType(ItemStack stack, @NotNull net.minecraft.world.entity.EquipmentSlot slotType) {
        return slotType == net.minecraft.world.entity.EquipmentSlot.MAINHAND;
    }

    /**
     * Starts the long native ADS use of the rifle.
     *
     * <p>Aiming down sights is main-hand only and needs a live, playing, non-spectator player; any other hand, state or side
     * passes without starting a use. Creative players aim exactly like survival players. There is deliberately no fire
     * callback here.
     *
     * @param level  level of the interaction
     * @param player interacting player
     * @param hand   interacting hand
     */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND || !player.isAlive() || player.isSpectator() || !player.isAddedToLevel()) {
            return InteractionResultHolder.pass(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return ADS_USE_DURATION;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BOW;
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @NotNull Item.TooltipContext context, @NotNull List<Component> tooltip,
          @NotNull TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("hud.mekanismarmory.gun.mode", getMode(stack).getTextComponent()));
    }

    @Override
    public boolean isEnchantable(@NotNull ItemStack stack) {
        return false;
    }

    /**
     * Stack-bound native radial data of the rifle.
     *
     * <p>The available modes are computed from the given stack on every {@link #getModes()} call, so the native radial menu
     * always reflects the current installed and enabled units. The network representation of a mode is its ordinal, matching
     * the native {@link GunMode#STREAM_CODEC}.
     */
    private static final class RifleRadialData extends RadialData<GunMode> {

        private final ItemStack stack;

        private RifleRadialData(ResourceLocation identifier, ItemStack stack) {
            super(identifier);
            this.stack = stack;
        }

        @Override
        public List<GunMode> getModes() {
            return GunModules.availableModes(stack);
        }

        @Override
        public boolean equals(Object other) {
            //The native selector keeps its original data while equals reports a match. Inventory sync can replace
            //the stack, so a changed set of available modes must rebuild the selector with the current stack.
            return other == this || super.equals(other)
                  && getModes().equals(((RifleRadialData) other).getModes());
        }

        @Override
        public int hashCode() {
            return 31 * super.hashCode() + getModes().hashCode();
        }

        @Nullable
        @Override
        public GunMode getDefaultMode(List<GunMode> modes) {
            return modes.contains(GunMode.LASER) ? GunMode.LASER : (modes.isEmpty() ? null : modes.get(0));
        }

        @Override
        public int tryGetNetworkRepresentation(IRadialMode mode) {
            return mode instanceof GunMode gunMode ? gunMode.ordinal() : -1;
        }

        @Override
        public int getNetworkRepresentation(GunMode mode) {
            return mode.ordinal();
        }

        @Nullable
        @Override
        public GunMode fromNetworkRepresentation(int networkRepresentation) {
            GunMode[] values = GunMode.values();
            if (networkRepresentation < 0 || networkRepresentation >= values.length) {
                return null;
            }
            return values[networkRepresentation];
        }
    }
}
