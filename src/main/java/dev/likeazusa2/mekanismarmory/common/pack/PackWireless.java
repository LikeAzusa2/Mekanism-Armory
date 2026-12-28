package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.gun.*;
import dev.likeazusa2.mekanismarmory.common.item.GunCanisterItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.security.IItemSecurityUtils;
import mekanism.api.security.SecurityMode;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.lib.frequency.FrequencyType;
import mekanism.common.lib.security.SecurityUtils;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.util.StorageUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

final class PackWireless {
    private static final int TRANSFER = 500;

    private static QIOFrequency linked(ServerPlayer p, ItemStack pack) {
        var binding = pack.get(MekanismDataComponents.QIO_FREQUENCY);
        if (binding == null || binding.identity().isEmpty() || !IItemSecurityUtils.INSTANCE.canAccess(p, pack)) return null;
        var f = binding.frequency().orElse(null);
        if (f == null || f.isRemoved() || !f.isValid() || !binding.identity().get().equals(f.getIdentity())) return null;
        if (f.getSecurity() != SecurityMode.PUBLIC && !f.ownerMatches(p.getUUID())
              && !SecurityUtils.get().isTrusted(f.getSecurity(), f.getOwner(), p.getUUID())) return null;
        return FrequencyType.QIO.getFrequency(f.getIdentity(), p.getUUID()) == f ? f : null;
    }

    private static long stored(ItemStack s) {
        var handler = Capabilities.CHEMICAL.getCapability(s);
        return handler == null ? 0 : handler.getChemicalInTank(0).getAmount();
    }

    static void swap(ItemStack pack, ItemStack gun) {
        if (!(gun.getItem() instanceof MekaRifleItem)) return;
        var mode = GunState.getMode(gun);
        if (!GunResources.usesCanister(mode)) return;
        int slot = GunResources.slotFor(mode);
        var old = GunState.getLoaded(gun, slot);
        var spec = GunShotSpec.forStack(gun, mode);
        if (spec == null || spec.materialCost() == 0 || !old.isEmpty() && stored(old) >= spec.materialCost()) return;
        var wanted = mode == GunMode.ACID ? ArmoryGunItems.ACID_CANISTER : ArmoryGunItems.RADIATION_CANISTER;
        var stock = PackStock.of(pack);
        for (int i = 0; i < stock.size(); i++) {
            var can = stock.get(i);
            if (can.is(wanted) && stored(can) >= spec.materialCost() && PackSupply.pay(pack, TRANSFER)) {
                var data = stock.edit(stock.size());
                data.set(i, old);
                PackStock.save(pack, data);
                GunState.setLoaded(gun, slot, can);
                return;
            }
        }
    }

    static void restock(ServerPlayer p, ItemStack pack) {
        var freq = linked(p, pack);
        if (freq == null) return;
        var energy = StorageUtils.getEnergyContainer(pack, 0);
        if (energy == null || energy.getEnergy() < TRANSFER) return;
        boolean acid = false, waste = false, returned = false;
        if (PackOption.CANISTERS.on(pack) || PackOption.RETURN_EMPTY.on(pack)) {
            var stock = PackStock.of(pack);
            for (int i = 0; i < stock.size(); i++) {
                var s = stock.peek(i);
                if (!(s.getItem() instanceof GunCanisterItem)) continue;
                long amount = stored(s);
                if (amount == GunCanisterItem.CAPACITY) {
                    if (s.is(ArmoryGunItems.ACID_CANISTER)) acid = true;
                    else waste = true;
                } else if (amount == 0 && !returned && PackOption.RETURN_EMPTY.on(pack) && energy.getEnergy() >= TRANSFER
                      && freq.massInsert(s, 1, Action.EXECUTE) == 1) {
                    var data = stock.edit(stock.size());
                    data.set(i, ItemStack.EMPTY);
                    PackStock.save(pack, data);
                    returned = true;
                    PackSupply.pay(pack, TRANSFER);
                }
            }
        }
        if (PackOption.CANISTERS.on(pack)) {
            if (!acid) withdraw(freq, pack, full(ArmoryGunItems.ACID_CANISTER.asStack()), 1);
            if (!waste) withdraw(freq, pack, full(ArmoryGunItems.RADIATION_CANISTER.asStack()), 1);
        }
        for (Ammo a : Ammo.TYPES) {
            int missing = a.target(pack, true) * 64 - PackStock.of(pack).count(a);
            if (missing > 0) withdraw(freq, pack, a.round(), Math.min(64, missing));
        }
    }

    private static ItemStack full(ItemStack key) {
        GunCanisterItem can = (GunCanisterItem) key.getItem();
        // Lookup key only. A real QIO stack must be extracted before anything enters the pack.
        mekanism.common.attachments.containers.ContainerType.CHEMICAL.createContainer(key, 0)
              .setStack(new ChemicalStack(can.acceptedChemical(), can.capacity()));
        return key;
    }

    private static void withdraw(QIOFrequency freq, ItemStack pack, ItemStack key, int limit) {
        if (key.isEmpty() || freq.getStored(key) == 0 || StorageUtils.getEnergyContainer(pack, 0).getEnergy() < TRANSFER) return;
        int n = Math.min(limit, PackStock.room(pack, key));
        if (n <= 0) return;
        var taken = freq.removeItem(key, n);
        if (taken.isEmpty()) return;
        PackStock.insert(pack, taken);
        if (!taken.isEmpty()) freq.addItem(taken);
        PackSupply.pay(pack, TRANSFER);
    }
}
