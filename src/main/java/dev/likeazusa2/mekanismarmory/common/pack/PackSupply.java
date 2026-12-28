package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunActions;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.*;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolActions;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperActions;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import java.util.WeakHashMap;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.security.IItemSecurityUtils;
import mekanism.common.util.StorageUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class PackSupply {
    private PackSupply() { }

    // Server only. Values never retain players, inventory, or worlds.
    private static final WeakHashMap<ServerPlayer, State> STATES = new WeakHashMap<>();
    private static final class State {
        int slot = -1, checked = -1, changed = -1;
        long fired = -100, ran = -1;
        PackStock idle;
        long targets;
    }

    public static ItemStack active(Inventory inv) {
        State state = inv.player instanceof ServerPlayer sp ? STATES.computeIfAbsent(sp, p -> new State()) : null;
        if (state != null && state.checked == inv.player.tickCount && state.changed == inv.getTimesChanged() && state.slot >= 0) {
            var cached = inv.getItem(state.slot);
            if (usable(inv, cached)) return cached;
        }
        int best = 0, slot = -1;
        for (int i = 0; i <= 36; i++) {
            int index = i == 36 ? Inventory.SLOT_OFFHAND : i;
            var candidate = inv.getItem(index);
            if (candidate.getItem() instanceof AmmoPack pack && pack.tier > best && usable(inv, candidate)) {
                best = pack.tier;
                slot = index;
                if (best == 5) break;
            }
        }
        if (state != null) {
            state.checked = inv.player.tickCount;
            state.changed = inv.getTimesChanged();
            state.slot = slot;
        }
        return slot < 0 ? ItemStack.EMPTY : inv.getItem(slot);
    }

    private static boolean usable(Inventory inv, ItemStack pack) {
        return PackOption.ENABLED.on(pack) && pack.getCount() == 1 && IItemSecurityUtils.INSTANCE.canAccess(inv.player, pack);
    }

    public static boolean preferSpare(Inventory inv) { return PackOption.SWAP.on(active(inv)); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void pickup(ItemEntityPickupEvent.Pre event) {
        var drop = event.getItemEntity();
        if (!(event.getPlayer() instanceof ServerPlayer p) || event.canPickup() == TriState.FALSE || !drop.isAlive()
              || drop.hasPickUpDelay() || drop.getTarget() != null && !drop.getTarget().equals(p.getUUID())
              || p.isSpectator() || p.containerMenu != p.inventoryMenu || busy(p) || !PackStock.allowed(drop.getItem())) return;
        ItemStack pack = active(p.getInventory());
        if (!PackOption.PICKUP.on(pack)) return;
        var original = drop.getItem();
        if (PackStock.room(pack, original) == 0) return;
        var left = original.copy();
        PackStock.insert(pack, left);
        int amount = original.getCount() - left.getCount();
        if (amount > 0) {
            dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(p, "ch1_ammo_packs");
            new dev.likeazusa2.mekanismarmory.common.codex.CodexProgress(p).discover("ch2_ammo_craft");
        }
        p.awardStat(Stats.ITEM_PICKED_UP.get(original.getItem()), amount);
        p.getInventory().setChanged();
        if (left.isEmpty()) {
            p.take(drop, amount);
            p.onItemPickup(drop);
            drop.discard();
            event.setCanPickup(TriState.FALSE);
        } else drop.setItem(left);
    }

    static boolean pay(ItemStack pack, int cost) {
        var energy = StorageUtils.getEnergyContainer(pack, 0);
        return energy != null && energy.getEnergy() >= cost &&
              energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL) == cost;
    }

    private static boolean busy(ServerPlayer p) {
        return GunActions.isReloading(p) || PistolActions.reloading(p) || SniperActions.isReloading(p);
    }

    public static void shot(ServerPlayer player, ItemStack weapon, GunMode mode) {
        dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(player, mode == null ? "ch2_pistol" : "ch2_rifle");
        if (mode == GunMode.LASER || mode != null && GunState.getMode(weapon) != mode) return;
        replenish(player, weapon, Ammo.selected(weapon));
    }

    public static void replenish(ServerPlayer player, ItemStack weapon, Ammo ammo) {
        if (player.getMainHandItem() != weapon || !player.isAlive() || player.containerMenu != player.inventoryMenu) return;
        var pack = active(player.getInventory());
        if (!(pack.getItem() instanceof AmmoPack item) || item.tier < 3) return;
        STATES.get(player).fired = player.level().getGameTime();
        if (ammo != null && PackOption.PHASE.on(pack)) feed(pack, weapon, ammo, item.tier == 4 ? 2000 : 1000);
        if (ammo == null && PackOption.CANISTERS.on(pack)) PackWireless.swap(pack, weapon);
    }

    private static boolean feed(ItemStack pack, ItemStack weapon, Ammo type, int cost) {
        var stock = PackStock.of(pack);
        if (stock.count(type) == 0) return false;
        var mag = type.installed(weapon);
        if (!type.accepts(mag) || type.count(mag) >= Ammo.capacity(mag) || !pay(pack, cost)) return false;
        type.fill(mag, type.count(mag) + 1);
        stock.spend(pack, type, -1, ItemStack.EMPTY);
        type.install(weapon, mag);
        return true;
    }

    public static void tick(ServerPlayer p, ItemStack pack) {
        long now = p.level().getGameTime();
        if (!p.isAlive() || p.isSpectator() || p.containerMenu != p.inventoryMenu || busy(p)
              || !(pack.getItem() instanceof AmmoPack item) || !PackOption.ENABLED.on(pack)) return;
        ItemStack gun = p.getMainHandItem();
        boolean supply = item.tier >= 3 && now % 2 == 0 && (gun.getItem() instanceof MekaRifleItem
              || gun.getItem() instanceof MekaPistolItem || gun.getItem() instanceof MekaSniperItem);
        boolean spare = now % 5 == 0 && PackOption.SPARE.on(pack);
        boolean wireless = (now + p.getId()) % 20 == 0 && PackOption.WIRELESS.on(pack);
        if (!supply && !spare && !wireless || active(p.getInventory()) != pack) return;
        State state = STATES.get(p);
        if (state.ran == now) return;
        state.ran = now;
        var energy = StorageUtils.getEnergyContainer(pack, 0);
        if (energy == null || energy.getEnergy() < item.cost) return;
        if (wireless) PackWireless.restock(p, pack);
        if (supply && SniperActions.phase(p) == SniperPhase.IDLE) {
            Ammo ammo = Ammo.selected(gun);
            if (ammo == null) {
                if (PackOption.CANISTERS.on(pack)) PackWireless.swap(pack, gun);
            } else {
                var loaded = ammo.installed(gun);
                boolean empty = loaded.isEmpty() || ammo.accepts(loaded) && ammo.count(loaded) == 0;
                if (empty && PackOption.SWAP.on(pack) && hasReplacement(p.getInventory(), pack, ammo, loaded.isEmpty())) {
                    if (gun.getItem() instanceof MekaPistolItem) PistolActions.autoSwap(p);
                    else if (gun.getItem() instanceof MekaRifleItem) GunActions.reload(p);
                    else SniperActions.reload(p);
                    if (busy(p)) return;
                }
                if (PackOption.TOP_UP.on(pack) && now - state.fired >= 40 && !GunActions.isFiring(p)) feed(pack, gun, ammo, item.cost);
            }
        }
        if (spare && PackStock.of(pack).used() > 0) {
            long targets = pack.getOrDefault(dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData.PACK_TARGETS, -1L);
            if (state.idle == PackStock.of(pack) && state.targets == targets) return;
            state.targets = targets;
            state.idle = fillSpare(pack, item.cost) ? null : PackStock.of(pack);
        }
    }

    private static boolean hasReplacement(Inventory inv, ItemStack pack, Ammo ammo, boolean noMagazine) {
        var stock = PackStock.of(pack);
        boolean loose = stock.count(ammo) > 0, shell = !noMagazine;
        for (int i = 0; i < stock.size() + 37; i++) {
            var s = i < stock.size() ? stock.peek(i) : inv.getItem(i == stock.size() + 36 ? Inventory.SLOT_OFFHAND : i - stock.size());
            if (ammo.accepts(s)) {
                if (ammo.count(s) > 0) return true;
                shell = true;
            } else if (!loose && Ammo.loose(s) == ammo) loose = true;
            if (shell && loose) return true;
        }
        return false;
    }

    private static boolean fillSpare(ItemStack pack, int cost) {
        var stock = PackStock.of(pack);
        int best = -1;
        Ammo chosen = null;
        for (Ammo a : Ammo.TYPES) {
            int desired = a.target(pack, false);
            if (desired == 0 || stock.count(a) == 0) continue;
            int full = 0, empty = -1, partial = -1;
            for (int i = 0; i < stock.size(); i++) {
                var s = stock.peek(i);
                if (!a.accepts(s)) continue;
                int n = a.count(s);
                if (n == Ammo.capacity(s)) full++;
                else if (n > 0 && partial < 0) partial = i;
                else if (n == 0 && empty < 0) empty = i;
            }
            if (full >= desired) continue;
            if (partial >= 0) { best = partial; chosen = a; break; }
            if (best < 0 && empty >= 0) { best = empty; chosen = a; }
        }
        if (chosen == null) return false;
        if (!pay(pack, cost)) return true;
        var mag = stock.get(best);
        chosen.fill(mag, chosen.count(mag) + 1);
        stock.spend(pack, chosen, best, mag);
        return true;
    }
}
