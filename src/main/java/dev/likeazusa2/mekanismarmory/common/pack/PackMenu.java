package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import java.util.ArrayList;
import java.util.List;
import mekanism.common.inventory.container.item.MekanismItemContainer;
import mekanism.common.inventory.container.slot.HotBarSlot;
import mekanism.common.inventory.slot.BasicInventorySlot;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

public final class PackMenu extends MekanismItemContainer {
    private final List<BasicInventorySlot> storage = new ArrayList<>();
    private final int pinned;
    private final AmmoPack item;
    private boolean ready;

    public PackMenu(int id, Inventory inv, InteractionHand hand, ItemStack stack) {
        super(ArmoryIndustryRegistration.PACK_MENU, id, inv, hand, stack);
        pinned = hand == InteractionHand.MAIN_HAND ? inv.selected : Inventory.SLOT_OFFHAND;
        item = (AmmoPack) stack.getItem();
        super.addSlotsAndOpen();
        ready = true;
    }

    @Override protected void addSlotsAndOpen() { } // The superclass constructor runs before storage is initialized.
    public InteractionHand hand() { return hand; }
    public ItemStack pack() { return inv.player.getItemInHand(hand); }
    public int tier() { return item.tier; }
    @Override public int getInventoryYOffset() { return 36 + item.slots / 9 * 18; }

    @Override protected void addSlots() {
        PackStock stock = PackStock.of(stack);
        for (int i = 0; i < item.slots; i++) {
            BasicInventorySlot slot = BasicInventorySlot.at(PackStock::allowed, this::save, 8 + i % 9 * 18, 19 + i / 9 * 18);
            slot.setStack(stock.get(i));
            storage.add(slot);
            addSlot(slot.createContainerSlot());
        }
    }

    private void save() {
        if (ready && !getLevel().isClientSide) {
            PackStock.save(stack, storage.stream().map(BasicInventorySlot::getStack).toList());
            if (inv.player instanceof net.minecraft.server.level.ServerPlayer p && PackStock.of(stack).used() > 0) {
                dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(p, "ch1_ammo_packs");
            }
            inv.setChanged();
        }
    }

    @Override public boolean stillValid(Player player) {
        return player == inv.player && super.stillValid(player) && (getLevel().isClientSide
              || pack() == stack && inv.getItem(pinned) == stack && stack.getCount() == 1 && canPlayerAccess(player));
    }

    @Override protected HotBarSlot createHotBarSlot(Inventory inv, int index, int x, int y) {
        return index == pinned ? new HotBarSlot(inv, index, x, y) {
            @Override public boolean mayPickup(Player p) { return false; }
            @Override public boolean mayPlace(ItemStack s) { return false; }
        } : super.createHotBarSlot(inv, index, x, y);
    }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (type == ClickType.SWAP && button == pinned || !stillValid(player)) return;
        super.clicked(slot, button, type, player);
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (player.containerMenu != this || !stillValid(player) || !getCarried().isEmpty() || id < 0) return false;
        if (id == 10 && tier() == 5 && player instanceof net.minecraft.server.level.ServerPlayer server) {
            ArmoryIndustryRegistration.PACK_FREQUENCY.tryOpenGui(server, hand, stack);
            return true;
        }
        if (id < PackOption.values().length) {
            PackOption flag = PackOption.values()[id];
            if (tier() < flag.tier) return false;
            flag.toggle(stack);
        } else if (!adjustTarget(stack,tier(),id)) return false;
        inv.setChanged();
        return true;
    }

    static boolean adjustTarget(ItemStack stack,int tier,int id) {
        if (id < 20 || id >= 44) return false;
        boolean qio = (id & 2) != 0;
        if (tier < (qio ? 5 : 2)) return false;
        Ammo.TYPES[(id - 20) / 4].adjust(stack, qio, (id & 1) == 0 ? -1 : 1);
        return true;
    }
}
