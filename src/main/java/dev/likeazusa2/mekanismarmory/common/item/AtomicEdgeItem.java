package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.combat.ActiveAbilityRouter;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.math.MathUtils;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.IModuleContainerItem;
import mekanism.common.content.gear.ModuleHelper;
import mekanism.common.content.gear.mekatool.ModuleAttackAmplificationUnit;
import mekanism.common.item.ItemEnergized;
import mekanism.common.registries.MekanismModules;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;

public final class AtomicEdgeItem extends ItemEnergized implements IModuleContainerItem {
    public static final double BASE_TOTAL_DAMAGE = 20;
    public static final double ATTACK_SPEED = 1.6;

    public AtomicEdgeItem(Properties properties) {
        super(IModuleHelper.INSTANCE.applyModuleContainerProperties(properties.stacksTo(1).rarity(Rarity.EPIC).setNoRepair()
              .component(DataComponents.TOOL, new Tool(SwordItem.createToolProperties().rules(), 1, 0))
              .component(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false)
              .attributes(ItemAttributeModifiers.builder()
                    .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, BASE_TOTAL_DAMAGE - 1,
                          AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .add(Attributes.ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_ID, ATTACK_SPEED - 4,
                          AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .build())));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        // Vanilla provides the live attack damage. Stored energy is shown with the module details.
    }

    @Override
    public void adjustAttributes(ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        IModule<ModuleAttackAmplificationUnit> module = getEnabledModule(stack, MekanismModules.ATTACK_AMPLIFICATION_UNIT);
        double bonus = 0;
        if (module != null) {
            int unitDamage = module.getCustomInstance().getDamage();
            long cost = attackEnergyCost(unitDamage);
            IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
            long available = energy == null ? 0 : energy.getEnergy();
            bonus = cost == 0 || available >= cost ? unitDamage : unitDamage * MathUtils.divideToLevel(available, cost);
        }
        event.replaceModifier(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, BASE_TOTAL_DAMAGE - 1 + bonus,
              AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        IModuleContainerItem.super.adjustAttributes(event);
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        if (attacker.level() instanceof ServerLevel level) {
            IModule<ModuleAttackAmplificationUnit> module = getEnabledModule(stack, MekanismModules.ATTACK_AMPLIFICATION_UNIT);
            if (module != null) {
                IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
                if (energy != null) {
                    energy.extract(attackEnergyCost(module.getCustomInstance().getDamage()), Action.EXECUTE, AutomationType.MANUAL);
                }
            }
            ArmorySounds.at(level, target.getBoundingBox().getCenter(), ArmorySounds.EDGE_STRIKE, .36F);
            if (attacker instanceof net.minecraft.server.level.ServerPlayer p) dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(p, "ch2_edge");
        }
        return true;
    }

    public static long attackEnergyCost(int bonusDamage) {
        return MathUtils.clampToLong(MekanismConfig.gear.mekaToolEnergyUsageWeapon.get() * (bonusDamage / 4D));
    }

    @Override
    public boolean canPerformAction(ItemStack stack, ItemAbility ability) {
        return ItemAbilities.DEFAULT_SWORD_ACTIONS.contains(ability);
    }

    /**
     * Starts the native use of the sword so the charged ability can gather.
     *
     * <p>The whole decision (main hand, installed and enabled Quantum Judgment Unit, no active cooldown, living non-spectator
     * player) belongs to {@link ActiveAbilityRouter#use(Level, Player, InteractionHand)}; without that unit the router answers
     * {@code pass}, so the ordinary sword behaviour is unchanged and no other ability of the item is affected.
     *
     * @param level  level of the player
     * @param player using player
     * @param hand   used hand
     *
     * @return the native use result of the charge
     */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return ActiveAbilityRouter.use(level, player, hand);
    }

    /**
     * Releases the charge through the native stop-use callback.
     *
     * <p>Forwarded unchanged to {@link ActiveAbilityRouter#releaseUsing(ItemStack, Level, LivingEntity, int)}, which ends
     * the charge without any cost, cooldown or effect when the unit, the stack, the hand, the charge time or the cooldown no
     * longer allow a release.
     *
     * @param stack             used stack
     * @param level             level of the user
     * @param entity            user that stopped using the stack
     * @param remainingUseTicks remaining use ticks of the native use
     */
    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remainingUseTicks) {
        ActiveAbilityRouter.releaseUsing(stack, level, entity, remainingUseTicks);
    }

    /**
     * Native maximum use duration of the charge. Only the hold time is bounded; the charge is released by stopping the use.
     *
     * @param stack  used stack
     * @param entity user of the stack
     *
     * @return the use duration of the charge
     */
    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return ActiveAbilityRouter.getUseDuration(stack, entity);
    }

    /**
     * Native use animation of the charge. Only the pose is borrowed from the bow; the sword still cannot block.
     *
     * @param stack used stack
     *
     * @return the use animation of the charge
     */
    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return ActiveAbilityRouter.getUseAnimation(stack);
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return !player.isCreative();
    }

    @Override
    public boolean isEnchantable(ItemStack stack) {
        return stack.getCount() == 1;
    }

    @Override
    public int getEnchantmentValue(ItemStack stack) {
        return 15;
    }

    @Override
    public boolean supportsEnchantment(ItemStack stack, Holder<Enchantment> enchantment) {
        return !enchantment.is(Enchantments.UNBREAKING) && !enchantment.is(Enchantments.MENDING)
              && super.supportsEnchantment(stack, enchantment);
    }

    @Override
    public boolean isPrimaryItemFor(ItemStack stack, Holder<Enchantment> enchantment) {
        return supportsEnchantment(stack, enchantment) && super.isPrimaryItemFor(stack, enchantment);
    }

    @Override
    public boolean isNotReplaceableByPickAction(ItemStack stack, Player player, int inventorySlot) {
        return super.isNotReplaceableByPickAction(stack, player, inventorySlot) || hasInstalledModules(stack);
    }

    @Override
    public void onDestroyed(ItemEntity item, DamageSource damageSource) {
        ModuleHelper.get().dropModuleContainerContents(item, damageSource);
    }
}
