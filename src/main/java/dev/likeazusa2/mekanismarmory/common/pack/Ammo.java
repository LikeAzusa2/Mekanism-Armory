package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.*;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import net.minecraft.world.item.ItemStack;

public enum Ammo {
    NORMAL(GunAmmoType.NORMAL, null), AP(GunAmmoType.ARMOR_PIERCING, null), HE(GunAmmoType.EXPLOSIVE, null),
    STAR(null, SniperAmmoType.STARPIERCER), PHASE(null, SniperAmmoType.NULLPOINT), PULSE(null, null);

    static final Ammo[] TYPES = values();
    private final GunAmmoType rifle;
    private final SniperAmmoType sniper;

    Ammo(GunAmmoType rifle, SniperAmmoType sniper) {
        this.rifle = rifle;
        this.sniper = sniper;
    }

    public ItemStack round() {
        if (rifle != null) return rifle.round();
        return sniper != null ? new ItemStack(sniper.getRoundItem()) : ArmoryPistolItems.STAR_PULSE.asStack();
    }

    public static Ammo loose(ItemStack stack) {
        if (stack.isEmpty()) return null;
        for (Ammo a : TYPES) {
            if (a.rifle != null ? dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems.isRoundFor(stack, a.rifle.mode())
                  : a.sniper != null ? a.sniper.matchesRound(stack) : stack.is(ArmoryPistolItems.STAR_PULSE)) return a;
        }
        return null;
    }

    public static Ammo selected(ItemStack weapon) {
        if (weapon.getItem() instanceof MekaPistolItem) return PULSE;
        if (weapon.getItem() instanceof MekaSniperItem) {
            var type = SniperState.getRounds(weapon) > 0 ? SniperState.getAmmoType(weapon) : SniperState.getAmmoPreference(weapon);
            return type == SniperAmmoType.NULLPOINT ? PHASE : STAR;
        }
        if (weapon.getItem() instanceof MekaRifleItem) {
            var mode = GunState.getMode(weapon);
            for (Ammo a : TYPES) if (a.rifle != null && a.rifle.mode() == mode) return a;
        }
        return null;
    }

    public static int capacity(ItemStack mag) {
        if (mag.getItem() instanceof GunMagazineItem item) return item.capacity();
        if (mag.getItem() instanceof SniperMagazineItem) return SniperMagazineItem.CAPACITY;
        return PistolState.isMagazine(mag) ? PistolState.CAPACITY : 0;
    }

    boolean accepts(ItemStack mag) {
        if (rifle != null) return mag.getItem() instanceof GunMagazineItem &&
              (GunState.getRounds(mag) == 0 || GunState.getAmmoType(mag) == rifle);
        if (sniper != null) return mag.getItem() instanceof SniperMagazineItem &&
              (SniperState.getRounds(mag) == 0 || SniperState.getAmmoType(mag) == sniper);
        return PistolState.isMagazine(mag);
    }

    public int count(ItemStack mag) {
        return rifle != null ? GunState.getRounds(mag) : sniper != null ? SniperState.getRounds(mag) : PistolState.rounds(mag);
    }

    void fill(ItemStack mag, int amount) {
        if (rifle != null) GunState.setAmmunition(mag, rifle, amount);
        else if (sniper != null) {
            SniperState.setAmmoType(mag, sniper);
            SniperState.setRounds(mag, amount);
        } else PistolState.setRounds(mag, amount);
    }

    ItemStack installed(ItemStack gun) {
        return rifle != null ? GunState.getLoaded(gun, GunState.MAGAZINE)
              : sniper != null ? SniperState.getMagazine(gun) : PistolState.magazine(gun);
    }

    void install(ItemStack gun, ItemStack mag) {
        if (rifle != null) GunState.setLoaded(gun, GunState.MAGAZINE, mag);
        else if (sniper != null) SniperState.setMagazine(gun, mag);
        else PistolState.install(gun, mag);
    }

    // Six ten-bit fields. Low four bits: full magazines. High six: stacks reserved from QIO.
    private static final long DEFAULTS = defaultTargets();

    private static long defaultTargets() {
        long fields = 0;
        for (Ammo a : TYPES) fields |= (1L | (1L << 4)) << (a.ordinal() * 10);
        return fields;
    }
    public int target(ItemStack pack, boolean qio) {
        long settings = pack.getOrDefault(ArmoryGunData.PACK_TARGETS, DEFAULTS);
        int shift = ordinal() * 10 + (qio ? 4 : 0);
        return (int)(settings >>> shift) & (qio ? 63 : 15);
    }

    void adjust(ItemStack pack, boolean qio, int delta) {
        long settings = pack.getOrDefault(ArmoryGunData.PACK_TARGETS, DEFAULTS);
        int shift = ordinal() * 10 + (qio ? 4 : 0);
        int change = Math.clamp(target(pack, qio) + delta, 0, qio ? 54 : 9) - target(pack, qio);
        pack.set(ArmoryGunData.PACK_TARGETS, settings + ((long) change << shift));
    }
}
