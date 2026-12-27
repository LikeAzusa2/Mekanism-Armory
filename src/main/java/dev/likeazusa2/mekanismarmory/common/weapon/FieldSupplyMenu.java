package dev.likeazusa2.mekanismarmory.common.weapon;

import dev.likeazusa2.mekanismarmory.common.gun.GunActions;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolActions;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperActions;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplies.Page;
import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplies.Row;
import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplies.Weapon;
import java.util.List;
import mekanism.api.security.IItemSecurityUtils;
import mekanism.api.security.SecurityMode;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.inventory.container.IEmptyContainer;
import mekanism.common.inventory.container.MekanismContainer;
import mekanism.common.lib.frequency.FrequencyType;
import mekanism.common.lib.security.SecurityUtils;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.registries.MekanismItems;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** Slotless terminal. The only client-selected values are the visible row and transfer direction. */
public final class FieldSupplyMenu extends MekanismContainer implements IEmptyContainer {
    public static final String LANG = "gui.mekanismarmory.supply.";
    private final int slot;
    private final ItemStack weapon;
    private final ItemStack dashboard;
    private final String frequencyName;
    @Nullable private final QIOFrequency frequency;
    private final Weapon kind;
    private final List<Page> pages;
    private final List<Row> rows;
    private final long[] stock;
    private final int[] carried;
    private final int[] result = {-1, 0};
    private long lastRefresh;
    private long lastAction = Long.MIN_VALUE;

    public FieldSupplyMenu(int id, Inventory bag, RegistryFriendlyByteBuf data) {
        this(id, bag, data.readEnum(Weapon.class), data.readUtf(), null);
    }

    private FieldSupplyMenu(int id, Inventory bag, Weapon kind, String frequencyName, @Nullable QIOFrequency frequency) {
        super(ArmoryIndustryRegistration.FIELD_SUPPLY_MENU, id, bag);
        this.kind = kind;
        this.frequencyName = frequencyName;
        this.frequency = frequency;
        slot = bag.selected;
        weapon = bag.player.getMainHandItem();
        dashboard = bag.player.getOffhandItem();
        pages = kind.pages();
        rows = pages.stream().flatMap(page -> page.rows().stream()).toList();
        stock = new long[rows.size()];
        carried = new int[rows.size()];
        addSlotsAndOpen();
        trackArray(stock);
        trackArray(carried);
        trackArray(result);
        if (frequency != null) refresh();
    }

    public static void open(ServerPlayer player, int slot) {
        if (player.containerMenu != player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()
              || slot != player.getInventory().selected) return;
        Weapon kind = Weapon.of(player.getMainHandItem());
        if (kind == null || !player.getOffhandItem().is(MekanismItems.PORTABLE_QIO_DASHBOARD)) return;
        if (!ready(player)) {
            player.displayClientMessage(Component.translatable(LANG + "busy"), true);
            return;
        }
        QIOFrequency frequency = linked(player, player.getOffhandItem());
        if (frequency == null) {
            player.displayClientMessage(Component.translatable(LANG + "unlinked"), true);
            return;
        }
        String name = frequency.getName();
        player.openMenu(new SimpleMenuProvider((id, bag, owner) -> new FieldSupplyMenu(id, bag, kind, name, frequency),
              Component.translatable(LANG + "title")), buf -> {
            buf.writeEnum(kind);
            buf.writeUtf(name);
        });
    }

    private static boolean ready(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !player.isUsingItem()
              && !GunActions.isReloading(player) && !GunActions.isFiring(player)
              && !PistolActions.reloading(player) && SniperActions.phase(player) == SniperPhase.IDLE;
    }

    @Nullable
    private static QIOFrequency linked(ServerPlayer player, ItemStack stack) {
        var security = IItemSecurityUtils.INSTANCE;
        if (!player.getUUID().equals(security.getOwnerUUID(stack)) || !security.canAccess(player, stack)) return null;
        var binding = stack.get(MekanismDataComponents.QIO_FREQUENCY);
        if (binding == null || binding.identity().isEmpty()) return null;
        QIOFrequency frequency = binding.frequency().orElse(null);
        if (frequency == null || frequency.isRemoved() || !frequency.isValid()
              || !binding.identity().get().equals(frequency.getIdentity())) return null;
        if (frequency.getSecurity() != SecurityMode.PUBLIC && !frequency.ownerMatches(player.getUUID())
              && !SecurityUtils.get().isTrusted(frequency.getSecurity(), frequency.getOwner(), player.getUUID())) return null;
        // Object identity also excludes a removed frequency recreated under the same name.
        return FrequencyType.QIO.getFrequency(binding.identity().get(), player.getUUID()) == frequency ? frequency : null;
    }

    @Override
    public boolean canPlayerAccess(Player player) {
        if (player != inv.player) return false;
        if (player.level().isClientSide) return true;
        return player instanceof ServerPlayer server && frequency != null && slot == inv.selected
              && server.getMainHandItem() == weapon && server.getOffhandItem() == dashboard
              && ready(server) && linked(server, dashboard) == frequency;
    }

    @Override
    public boolean stillValid(Player player) {
        return canPlayerAccess(player);
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (frequency == null || button < 0 || button >= rows.size() * 2 || player.containerMenu != this
              || !getCarried().isEmpty() || !canPlayerAccess(player)) return false;
        long now = player.level().getGameTime();
        if (lastAction == now) return false;
        lastAction = now;
        Row row = rows.get(button / 2);
        int moved = (button & 1) == 0 ? row.withdraw(inv, frequency) : row.deposit(inv, frequency);
        if (moved != 0) {
            inv.setChanged();
            var event = (button & 1) == 0 ? ArmorySounds.QIO_WITHDRAW : ArmorySounds.QIO_DEPOSIT;
            player.playNotifySound(event.get(), SoundSource.PLAYERS, .34F, 1F);
        }
        result[0] = button;
        result[1] = moved;
        refresh();
        return true;
    }

    private void refresh() {
        if (frequency == null) return;
        for (int i = 0; i < rows.size(); i++) {
            stock[i] = rows.get(i).stored(frequency);
            carried[i] = rows.get(i).carried(inv);
        }
        lastRefresh = inv.player.level().getGameTime();
    }

    @Override
    public void broadcastChanges() {
        if (frequency != null && inv.player.level().getGameTime() - lastRefresh >= 10 && canPlayerAccess(inv.player)) refresh();
        super.broadcastChanges();
    }

    public Weapon kind() { return kind; }
    public String frequencyName() { return frequencyName; }
    public List<Page> pages() { return pages; }
    public Row row(int index) { return rows.get(index); }
    public long stock(int index) { return stock[index]; }
    public int carried(int index) { return carried[index]; }
    public int lastButton() { return result[0]; }
    public int transferred() { return result[1]; }
}
