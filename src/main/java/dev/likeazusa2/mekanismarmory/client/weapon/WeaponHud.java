package dev.likeazusa2.mekanismarmory.client.weapon;

import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.GunClientState;
import dev.likeazusa2.mekanismarmory.client.omega.input.FoldHud;
import dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperClientState;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.GunCanisterItem;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.network.OmegaScanPayload;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaShieldState;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline;
import dev.likeazusa2.mekanismarmory.common.pack.*;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.gear.IHUDElement;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.HUDElement;
import mekanism.common.content.gear.HUDElement.HUDColor;
import mekanism.common.tags.MekanismTags;
import mekanism.common.util.StorageUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Numeric-only additions to the native helmet HUD, never an independent GUI overlay. */
public final class WeaponHud {
    private WeaponHud() { }

    public enum Icon {
        LASER, RADIATION, NORMAL, ARMOR_PIERCING, EXPLOSIVE, ACID, STARPIERCER, NULLPOINT,
        ENERGY, CHARGING, READY, RELOAD, LOAD_ROUNDS, RECOVERY,
        CORE, CORE_SHIELD, MODULE_SHIELD,
        NO_ENERGY, NO_AMMO, NO_CANISTER, WRONG_CONTAINER, NO_REPLACEMENT, DISABLED, BUSY;

        private final ResourceLocation texture = MekanismArmory.id(
              "gui/hud/weapon/" + name().toLowerCase(Locale.ROOT) + ".png");

        public ResourceLocation texture() { return texture; }
    }

    /** Chat keeps the world HUD visible without enabling any gameplay input. */
    public static boolean hudVisible(Minecraft mc) {
        return !mc.options.hideGui && (mc.screen == null || mc.screen instanceof ChatScreen);
    }

    /** Called by the client-only ModuleContainer mixin, including its empty-container return. */
    public static List<IHUDElement> elements(Player player, ItemStack stack) {
        Minecraft mc = Minecraft.getInstance();
        if (player != mc.player || mc.level == null || !hudVisible(mc)
              || !player.isAlive() || player.isSpectator() || !MekanismConfig.client.enableHUD.get()
              || !player.getItemBySlot(EquipmentSlot.HEAD).is(MekanismTags.Items.MEKASUIT_HUD_RENDERER)) {
            return List.of();
        }
        if (stack == player.getItemBySlot(EquipmentSlot.FEET) && stack.getItem() instanceof OmegaArmorItem) {
            IHUDElement fold = FoldHud.helmetRow();
            return fold == null ? List.of() : List.of(fold);
        }
        //Omega armor HUD: only the worn helmet's own module container contributes the rows, so the four armor pieces never add
        //the same pool rows four times. The native MekaHUD helmet rows are still returned by the original method and the mixin
        //appends these additions to them.
        if (stack.getItem() instanceof OmegaArmorItem armor && armor.getType().getSlot() == EquipmentSlot.HEAD
              && stack == player.getItemBySlot(EquipmentSlot.HEAD)) {
            return omegaHelmet(player);
        }
        if (stack != player.getMainHandItem()) {
            return List.of();
        }
        List<IHUDElement> result = new ArrayList<>(4);
        if (stack.getItem() instanceof MekaRifleItem) {
            rifle(result, player, stack);
        } else if (stack.getItem() instanceof MekaSniperItem) {
            sniper(result, player, stack, mc.getTimer().getGameTimeDeltaPartialTick(true));
        } else if (stack.getItem() instanceof MekaPistolItem && !PackSupply.active(player.getInventory()).isEmpty()) {
            int n = PistolState.rounds(stack);
            add(result, Icon.LOAD_ROUNDS, n + "/" + PistolState.CAPACITY, levelColor(n, PistolState.CAPACITY));
        } else {
            return List.of();
        }
        Ammo ammo = Ammo.selected(stack);
        if (ammo != null) {
            var pack = PackSupply.active(player.getInventory());
            if (!pack.isEmpty()) {
                int count = PackStock.of(pack).count(ammo);
                var power = StorageUtils.getEnergyContainer(pack, 0);
                boolean phase = PackOption.PHASE.on(pack) && power != null &&
                      power.getEnergy() >= (((AmmoPack)pack.getItem()).tier == 4 ? 2000 : 1000);
                var icon = phase ? Icon.READY.texture() : Icon.LOAD_ROUNDS.texture();
                if (PackOption.WIRELESS.on(pack) && power != null && power.getEnergy() >= 500 &&
                      pack.has(mekanism.common.registries.MekanismDataComponents.QIO_FREQUENCY))
                    icon = ResourceLocation.fromNamespaceAndPath("mekanism", "gui/frequency.png");
                result.add(HUDElement.of(icon, Component.literal(Integer.toString(count)), count > 0 ? HUDColor.REGULAR : HUDColor.WARNING));
            }
        }
        return result;
    }

    /**
     * HUD rows of the Omega helmet: the singularity core pools and set status plus the tactical scan readout.
     *
     * <p>The pools come from the persisted, network-synchronized chest component and the same capacity getters the defense
     * pipeline uses, so the displayed balance is the real balance (no combat dependency, no client-side estimate). The scan
     * and aim rows read the display-only {@link OmegaAbilityClientState}; they expire on their own when the server stops
     * sending results, so a disabled unit or an empty scan clears the HUD.
     */
    private static List<IHUDElement> omegaHelmet(Player player) {
        OmegaShieldState shield = OmegaDefense.shieldState(player);
        double moduleCapacity = OmegaDefense.moduleCapacity(player);
        double coreCapacity = OmegaDefense.coreCapacity(player);
        boolean fullSet = coreCapacity > 0.0D;
        List<IHUDElement> result = new ArrayList<>(4);
        //Module pool fed by the Event Horizon unit.
        if (moduleCapacity > 0.0D && ArmoryOmegaModules.flag(player, Kind.EVENT_HORIZON, "shield_hud")) {
            add(result, Icon.MODULE_SHIELD, Component.literal(points(shield.module(), moduleCapacity)),
                  poolColor(shield.module(), moduleCapacity));
        }
        //Core pool is only meaningful (and only persisted) on an exact full set.
        if (fullSet) {
            add(result, Icon.CORE_SHIELD, Component.literal(points(shield.core(), coreCapacity)),
                  poolColor(shield.core(), coreCapacity));
        }
        add(result, Icon.CORE, Component.translatable(fullSet
              ? "hud.mekanismarmory.omega_core_set"
              : "hud.mekanismarmory.omega_core_unset"), fullSet ? HUDColor.REGULAR : HUDColor.WARNING);
        if (!dev.likeazusa2.mekanismarmory.client.pistol.PistolHud.active()) scan(result, player);
        return result;
    }

    /** Displays up to three nearest scanned targets and the last applied aim correction, if still valid. */
    private static void scan(List<IHUDElement> result, Player player) {
        List<OmegaScanPayload.Entry> targets = OmegaAbilityClientState.scanTargets();
        for (int i = 0; i < targets.size() && i < 3; i++) {
            OmegaScanPayload.Entry target = targets.get(i);
            add(result, Icon.LASER, Component.translatable("hud.mekanismarmory.omega_scan_target",
                  (int) Math.ceil(target.distance()), (int) Math.floor(target.health()), target.armor()), HUDColor.REGULAR);
        }
        float aim = OmegaAbilityClientState.aimDegrees();
        if (aim > 0.01F && ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "servo_hud")) {
            add(result, Icon.READY, Component.translatable("hud.mekanismarmory.omega_aim",
                  String.format(Locale.ROOT, "%.1f", aim)), HUDColor.WARNING);
        }
    }

    private static String points(double amount, double capacity) {
        return (int) Math.floor(Math.max(0.0D, amount)) + "/" + (int) Math.floor(Math.max(0.0D, capacity));
    }

    private static HUDColor poolColor(double amount, double capacity) {
        if (capacity <= 0.0D || amount <= 0.0D) return HUDColor.DANGER;
        return amount / capacity <= 0.2D ? HUDColor.WARNING : HUDColor.REGULAR;
    }

    private static void rifle(List<IHUDElement> result, Player player, ItemStack stack) {
        GunMode mode = GunState.getMode(stack);
        Icon fault = null;
        if (mode == GunMode.NORMAL || mode == GunMode.ARMOR_PIERCING || mode == GunMode.EXPLOSIVE) {
            ItemStack loaded = GunState.getLoaded(stack, GunState.MAGAZINE);
            if (loaded.isEmpty()) {
                add(result, modeIcon(mode), "0/0", HUDColor.DANGER);
                fault = Icon.NO_AMMO;
            } else if (!(loaded.getItem() instanceof GunMagazineItem magazine)
                  || (GunState.getRounds(loaded) > 0 && !GunMagazineItem.isMagazineFor(loaded, mode))) {
                add(result, modeIcon(mode), "", HUDColor.DANGER);
                fault = Icon.WRONG_CONTAINER;
            } else {
                int rounds = GunState.getRounds(loaded);
                add(result, modeIcon(mode), rounds + "/" + magazine.capacity(), levelColor(rounds, magazine.capacity()));
                if (rounds == 0) fault = Icon.NO_AMMO;
            }
        } else if (mode == GunMode.RADIATION || mode == GunMode.ACID) {
            int slot = mode == GunMode.RADIATION ? GunState.RADIATION_CANISTER : GunState.ACID_CANISTER;
            GunCanisterItem.Kind expected = mode == GunMode.RADIATION ? GunCanisterItem.Kind.RADIATION : GunCanisterItem.Kind.ACID;
            ItemStack loaded = GunState.getLoaded(stack, slot);
            if (loaded.isEmpty()) {
                add(result, modeIcon(mode), "0%", HUDColor.DANGER);
                fault = Icon.NO_CANISTER;
            } else if (!(loaded.getItem() instanceof GunCanisterItem canister) || canister.kind() != expected) {
                add(result, modeIcon(mode), "", HUDColor.DANGER);
                fault = Icon.WRONG_CONTAINER;
            } else {
                long amount = chemicalAmount(loaded, canister);
                add(result, modeIcon(mode), amount < 0 ? "" : percent(amount, canister.capacity()),
                      amount < 0 ? HUDColor.DANGER : levelColor(amount, canister.capacity()));
                if (amount < 0) fault = Icon.WRONG_CONTAINER;
                else if (amount == 0) fault = Icon.NO_AMMO;
            }
        } else {
            add(result, Icon.LASER, "", HUDColor.REGULAR);
        }
        energy(result, stack);
        if (GunClientState.isHudReloading()) {
            String progress = actionPercent(GunClientState.reloadProgress());
            LoadingKind kind = GunClientState.reloadKindFor(player.getUUID());
            boolean loose = kind == LoadingKind.LOOSE || kind == LoadingKind.FILL_SWAP;
            if (loose) {
                int planned = GunClientState.plannedRoundsFor(player.getUUID());
                int inserted = LoadingTimeline.inserted(GunClientState.reloadElapsedFor(player.getUUID()), planned, 16, 2);
                progress += " " + inserted + "/" + planned;
            }
            add(result, loose ? Icon.LOAD_ROUNDS : Icon.RELOAD, progress, HUDColor.REGULAR);
        }
        String failure = GunClientState.failureKey();
        if (failure != null) fault = failureIcon(failure);
        if (fault != null) add(result, fault, "", HUDColor.DANGER);
    }

    private static void sniper(List<IHUDElement> result, Player player, ItemStack stack, float partial) {
        int rounds = SniperState.getRounds(stack);
        Icon ammo = SniperState.getAmmoType(stack) == SniperAmmoType.STARPIERCER ? Icon.STARPIERCER : Icon.NULLPOINT;
        add(result, ammo, rounds + "/" + SniperMagazineItem.CAPACITY, levelColor(rounds, SniperMagazineItem.CAPACITY));
        energy(result, stack);
        SniperPhase phase = SniperClientState.phaseFor(player.getUUID(), stack, partial);
        var state = SniperClientState.serverStateFor(player.getUUID(), stack);
        if (phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED) {
            boolean ready = phase == SniperPhase.CHARGED && state != null && state.phase() == SniperPhase.CHARGED;
            add(result, ready ? Icon.READY : Icon.CHARGING, ready ? "100%"
                  : actionPercent(SniperClientState.chargeProgressFor(player.getUUID(), stack, partial)), HUDColor.REGULAR);
        } else if (SniperClientState.reloading(phase)) {
            double duration = state == null ? 1 : Math.max(1, state.durationTicks());
            double elapsed = SniperClientState.phaseElapsedTicksFor(player.getUUID(), stack, partial);
            boolean loose = phase == SniperPhase.RELOAD_LOOSE || phase == SniperPhase.RELOAD_FILL_SWAP;
            String progress = actionPercent(elapsed / duration);
            if (loose && state != null) {
                progress += " " + LoadingTimeline.inserted(elapsed, state.plannedRounds(), 24, 8) + "/" + state.plannedRounds();
            }
            add(result, loose ? Icon.LOAD_ROUNDS : Icon.RELOAD, progress, HUDColor.REGULAR);
        } else if (phase == SniperPhase.FIRE || phase == SniperPhase.BOLT || phase == SniperPhase.RECOVERY
              || SniperState.getReadyUntil(stack) > player.level().getGameTime()) {
            add(result, Icon.RECOVERY, "", HUDColor.REGULAR);
        }
        String failure = SniperClientState.failureKeyFor(player.getUUID(), stack);
        Icon fault = failure == null ? (rounds == 0 ? Icon.NO_AMMO : null) : failureIcon(failure);
        if (fault != null) add(result, fault, "", HUDColor.DANGER);
    }

    private static Icon modeIcon(GunMode mode) {
        return switch (mode) {
            case LASER -> Icon.LASER;
            case RADIATION -> Icon.RADIATION;
            case NORMAL -> Icon.NORMAL;
            case ARMOR_PIERCING -> Icon.ARMOR_PIERCING;
            case EXPLOSIVE -> Icon.EXPLOSIVE;
            case ACID -> Icon.ACID;
        };
    }

    private static Icon failureIcon(String key) {
        return switch (key.substring(key.lastIndexOf('.') + 1)) {
            case "no_energy" -> Icon.NO_ENERGY;
            case "no_ammo" -> Icon.NO_AMMO;
            case "no_canister" -> Icon.NO_CANISTER;
            case "no_replacement" -> Icon.NO_REPLACEMENT;
            case "disabled" -> Icon.DISABLED;
            case "reloading" -> Icon.RELOAD;
            case "recovering" -> Icon.RECOVERY;
            default -> Icon.BUSY;
        };
    }

    private static void energy(List<IHUDElement> result, ItemStack stack) {
        var container = StorageUtils.getEnergyContainer(stack, 0);
        long stored = container == null ? 0 : container.getEnergy();
        long capacity = container == null ? 0 : container.getMaxEnergy();
        add(result, Icon.ENERGY, percent(stored, capacity), levelColor(stored, capacity));
    }

    /** -1 denotes an incompatible chemical, rather than presenting it as usable ammunition. */
    private static long chemicalAmount(ItemStack stack, GunCanisterItem canister) {
        IChemicalHandler handler = stack.getCapability(Capabilities.CHEMICAL.item());
        if (handler == null) return 0;
        long amount = 0;
        for (int i = 0; i < handler.getChemicalTanks(); i++) {
            var chemical = handler.getChemicalInTank(i);
            if (!chemical.isEmpty()) {
                if (chemical.getChemical() != canister.acceptedChemical().value()) return -1;
                amount += chemical.getAmount();
            }
        }
        return amount;
    }

    private static String percent(long amount, long capacity) {
        return (capacity <= 0 ? 0 : (int) Math.clamp(Math.floor(100D * amount / capacity), 0D, 100D)) + "%";
    }

    /** Interpolation cannot announce a committed reload or a server-confirmed full charge. */
    private static String actionPercent(double progress) {
        return (int) Math.clamp(Math.floor(progress * 100), 0D, 99D) + "%";
    }

    private static HUDColor levelColor(long amount, long capacity) {
        if (amount <= 0 || capacity <= 0) return HUDColor.DANGER;
        return (double) amount / capacity <= .2D ? HUDColor.WARNING : HUDColor.REGULAR;
    }

    private static void add(List<IHUDElement> result, Icon icon, Component text, HUDColor color) {
        result.add(HUDElement.of(icon.texture(), text, color));
    }

    private static void add(List<IHUDElement> result, Icon icon, String numbers, HUDColor color) {
        add(result, icon, numbers.isEmpty() ? Component.empty() : Component.literal(numbers), color);
    }
}
