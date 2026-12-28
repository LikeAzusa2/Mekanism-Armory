package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.math.MathUtils;
import mekanism.common.item.gear.ItemMekaSuitArmor;
import mekanism.common.registries.MekanismModules;
import mekanism.common.util.ChemicalUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingBreatheEvent;
import net.neoforged.neoforge.event.entity.living.LivingDrownEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** The horizon has no ambient oxygen. Actual fluids still use their own native breathing hooks. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class HorizonEnvironment {
    private static final ResourceKey<DamageType> VACUUM = ResourceKey.create(Registries.DAMAGE_TYPE, MekanismArmory.id("vacuum"));
    private static final AttributeModifier GRAVITY = new AttributeModifier(MekanismArmory.id("horizon_gravity"),
          -0.65, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    private static final AttributeModifier LANDING = new AttributeModifier(MekanismArmory.id("horizon_landing"),
          1.0 / 0.35 - 1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    private HorizonEnvironment() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == HorizonTransit.LEVEL
              && event.getEntity() instanceof LivingEntity living) {
            setGravity(living, true);
        }
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == HorizonTransit.LEVEL
              && event.getEntity() instanceof LivingEntity living) {
            setGravity(living, false);
        }
    }

    @SubscribeEvent
    public static void onTravel(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getFrom() == HorizonTransit.LEVEL || event.getTo() == HorizonTransit.LEVEL) {
            setGravity(event.getEntity(), event.getTo() == HorizonTransit.LEVEL);
        }
    }

    private static void setGravity(LivingEntity entity, boolean enabled) {
        var gravity = entity.getAttribute(Attributes.GRAVITY);
        var landing = entity.getAttribute(Attributes.SAFE_FALL_DISTANCE);
        if (enabled) {
            if (gravity != null) gravity.addOrUpdateTransientModifier(GRAVITY);
            if (landing != null) landing.addOrUpdateTransientModifier(LANDING);
        } else {
            if (gravity != null) gravity.removeModifier(GRAVITY.id());
            if (landing != null) landing.removeModifier(LANDING.id());
        }
    }

    private static boolean exposed(LivingEntity entity) {
        return entity.level().dimension() == HorizonTransit.LEVEL && entity.isAlive()
              && !(entity instanceof ArmorStand) && !entity.isSpectator()
              && !(entity instanceof Player player && player.getAbilities().invulnerable)
              && entity.getEyeInFluidType().isAir();
    }

    @SubscribeEvent
    public static void breathe(LivingBreatheEvent event) {
        LivingEntity entity = event.getEntity();
        if (!exposed(entity)) return;
        boolean protectedSuit = OmegaArmorItem.fullSet(entity) || poweredBreather(entity);
        event.setCanBreathe(protectedSuit);
        // A protected wearer who equips a suit mid-suffocation must not take another tick of damage.
        if (protectedSuit && entity.getAirSupply() < 0) event.setRefillAirAmount(1 - entity.getAirSupply());
    }

    private static boolean poweredBreather(LivingEntity entity) {
        var helmet = entity.getItemBySlot(EquipmentSlot.HEAD);
        if (!(helmet.getItem() instanceof ItemMekaSuitArmor)) return false;
        var module = IModuleHelper.INSTANCE.getIfEnabled(helmet, MekanismModules.ELECTROLYTIC_BREATHING_UNIT);
        if (module == null) return false;
        // Native electrolysis looks for water or rain, neither is present in vacuum. Pay its cost for one air unit.
        long cost = MathUtils.multiplyClamped(2, ChemicalUtil.hydrogenEnergyDensity());
        if (!module.canUseEnergy(entity, helmet, cost)) return false;
        return entity.level().isClientSide() || module.useEnergy(entity, helmet, cost) == cost;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void suffocation(LivingDrownEvent event) {
        LivingEntity entity = event.getEntity();
        if (!event.isDrowning() || !exposed(entity)) return;
        // CommonHooks resets air to zero after this event. Keep its cadence but omit bubbles and the drowning message.
        float amount = event.getDamageAmount();
        event.setBubbleCount(0);
        event.setDamageAmount(0);
        if (entity.level() instanceof ServerLevel level && amount > 0) {
            entity.hurt(level.damageSources().source(VACUUM), amount);
        }
    }
}
