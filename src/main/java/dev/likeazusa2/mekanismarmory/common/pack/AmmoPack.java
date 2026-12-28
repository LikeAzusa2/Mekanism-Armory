package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import java.util.List;
import mekanism.api.security.IItemSecurityUtils;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.capabilities.ICapabilityAware;
import mekanism.common.capabilities.security.SecurityObject;
import mekanism.common.lib.frequency.FrequencyType;
import mekanism.common.lib.frequency.IFrequencyItem;
import mekanism.common.registration.impl.ItemRegistryObject;
import mekanism.common.util.MekanismUtils;
import mekanism.common.util.StorageUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

public class AmmoPack extends Item implements ICapabilityAware {
    public static final String LANG = "gui.mekanismarmory.pack.";
    public static final List<ItemRegistryObject<AmmoPack>> ITEMS = List.of(
          create(1, 9, 0, 0), create(2, 18, 10, 100), create(3, 27, 40, 80),
          create(4, 36, 160, 50), create(5, 54, 640, 25));
    public final int tier, slots, cost;

    public static void register() { PackUpgradeRecipe.register(); }

    private static ItemRegistryObject<AmmoPack> create(int tier, int slots, int mj, int cost) {
        ItemRegistryObject<AmmoPack> item = ArmoryItems.ITEMS.registerUnburnable("meka_ap0" + tier,
              p -> tier == 5 ? new Wireless(p, slots, cost) : new AmmoPack(p, tier, slots, cost));
        if (mj > 0) item.addAttachedContainerCapabilities(ContainerType.ENERGY, () -> EnergyContainersBuilder.builder()
              .addBasic(() -> mj * 10_000L, () -> mj * 1_000_000L).build());
        return item;
    }

    private AmmoPack(Properties p, int tier, int slots, int cost) {
        super(p.stacksTo(1));
        this.tier = tier;
        this.slots = slots;
        this.cost = cost;
    }

    private static final class Wireless extends AmmoPack implements IFrequencyItem {
        private Wireless(Properties p, int slots, int cost) { super(p, 5, slots, cost); }
        @Override public FrequencyType<?> getFrequencyType() { return FrequencyType.QIO; }
    }

    @Override public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slot, boolean held) {
        if (tier > 1 && entity instanceof ServerPlayer player) PackSupply.tick(player, stack);
    }

    @Override public boolean canFitInsideContainerItems() { return false; }

    @Override
    public void attachCapabilities(RegisterCapabilitiesEvent event) {
        var sec = IItemSecurityUtils.INSTANCE;
        event.registerItem(sec.ownerCapability(), (stack, ctx) -> new SecurityObject(stack), this);
        event.registerItem(sec.securityCapability(), (stack, ctx) -> new SecurityObject(stack), this);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level world, Player player, InteractionHand hand) {
        ItemStack pack = player.getItemInHand(hand);
        var sec = IItemSecurityUtils.INSTANCE;
        if (!sec.canAccess(player, pack)) return InteractionResultHolder.fail(pack);
        if (player instanceof ServerPlayer server && player.containerMenu == player.inventoryMenu) {
            if (sec.getOwnerUUID(pack) == null) new SecurityObject(pack).setOwnerUUID(player.getUUID());
            if (player.isShiftKeyDown()) {
                PackOption.ENABLED.toggle(pack);
                player.displayClientMessage(Component.translatable(LANG + (PackOption.ENABLED.on(pack) ? "on" : "off")), true);
            } else ArmoryIndustryRegistration.PACK_MENU.tryOpenGui(server, hand, pack);
        }
        return InteractionResultHolder.sidedSuccess(pack, world.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        IItemSecurityUtils.INSTANCE.addSecurityTooltip(stack, lines);
        if (tier == 5) MekanismUtils.addFrequencyItemTooltip(stack, lines);
        if (tier > 1) StorageUtils.addStoredEnergy(stack, lines, true);
        lines.add(Component.translatable(LANG + "slots", PackStock.of(stack).used(), slots).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(LANG + "feature" + tier).withStyle(ChatFormatting.AQUA));
        if (!PackOption.ENABLED.on(stack)) lines.add(Component.translatable(LANG + "off").withStyle(ChatFormatting.RED));
        lines.add(Component.translatable(LANG + "use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
