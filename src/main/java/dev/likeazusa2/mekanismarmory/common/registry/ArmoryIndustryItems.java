package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinker;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineTuner;
import java.util.List;
import mekanism.common.registration.impl.ItemDeferredRegister;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.Item;

/** Materials share Armory's single item register, including its native capability listeners. */
public final class ArmoryIndustryItems {
    public static final ItemDeferredRegister ITEMS = ArmoryItems.ITEMS;
    public static final ItemRegistryObject<PipelineTuner> PIPELINE_TUNER = ITEMS.registerUnburnable("pipeline_tuner", PipelineTuner::new);
    public static final ItemRegistryObject<WirelessLinker> WIRELESS_LINKER = ITEMS.registerUnburnable("wireless_linker", WirelessLinker::new);
    public static final ItemRegistryObject<Item> PICKLED_STEEL = ITEMS.registerUnburnable("pickled_steel");
    public static final ItemRegistryObject<Item> ANNEALED_STEEL = ITEMS.registerUnburnable("annealed_steel");
    public static final ItemRegistryObject<Item> SPRING_STEEL = ITEMS.registerUnburnable("spring_steel");
    public static final ItemRegistryObject<Item> SMALL_CASING = ITEMS.registerUnburnable("small_casing");
    public static final ItemRegistryObject<Item> HEAVY_CASING = ITEMS.registerUnburnable("heavy_casing");
    public static final ItemRegistryObject<Item> LIGHT_MAGAZINE_BODY = ITEMS.registerUnburnable("light_magazine_body");
    public static final ItemRegistryObject<Item> HEAVY_MAGAZINE_BODY = ITEMS.registerUnburnable("heavy_magazine_body");
    public static final ItemRegistryObject<Item> MAGAZINE_SPRING = ITEMS.registerUnburnable("magazine_spring");
    public static final ItemRegistryObject<Item> MAGAZINE_FOLLOWER = ITEMS.registerUnburnable("magazine_follower");
    public static final ItemRegistryObject<Item> SEALED_CANISTER_BODY = ITEMS.registerUnburnable("sealed_canister_body");
    public static final ItemRegistryObject<Item> ACID_LINER = ITEMS.registerUnburnable("acid_liner");
    public static final ItemRegistryObject<Item> SHIELDING_BLANK = ITEMS.registerUnburnable("shielding_blank");
    public static final ItemRegistryObject<Item> SHIELDING_LINER = ITEMS.registerUnburnable("shielding_liner");
    public static final ItemRegistryObject<Item> SOFT_TIP_BLANK = ITEMS.registerUnburnable("soft_tip_blank");
    public static final ItemRegistryObject<Item> NORMAL_TIP = ITEMS.registerUnburnable("normal_tip");
    public static final ItemRegistryObject<Item> ARMOR_PIERCING_BLANK = ITEMS.registerUnburnable("armor_piercing_blank");
    public static final ItemRegistryObject<Item> STRENGTHENED_AP_BLANK = ITEMS.registerUnburnable("strengthened_ap_blank");
    public static final ItemRegistryObject<Item> ARMOR_PIERCING_TIP = ITEMS.registerUnburnable("armor_piercing_tip");
    public static final ItemRegistryObject<Item> HOLLOW_TIP = ITEMS.registerUnburnable("hollow_tip");
    public static final ItemRegistryObject<Item> EXPLOSIVE_TIP = ITEMS.registerUnburnable("explosive_tip");
    public static final ItemRegistryObject<Item> DENSE_CORE_BLANK = ITEMS.registerUnburnable("dense_core_blank");
    public static final ItemRegistryObject<Item> STRENGTHENED_DENSE_BLANK = ITEMS.registerUnburnable("strengthened_dense_blank");
    public static final ItemRegistryObject<Item> STARPIERCER_TIP = ITEMS.registerUnburnable("starpiercer_tip");
    public static final ItemRegistryObject<Item> INACTIVE_NULLPOINT_CORE = ITEMS.registerUnburnable("inactive_nullpoint_core");
    public static final ItemRegistryObject<Item> ACTIVE_NULLPOINT_CORE = ITEMS.registerUnburnable("active_nullpoint_core");
    public static final ItemRegistryObject<Item> NULLPOINT_TIP = ITEMS.registerUnburnable("nullpoint_tip");

    public static final List<ItemRegistryObject<Item>> MATERIALS = List.of(PICKLED_STEEL, ANNEALED_STEEL, SPRING_STEEL,
          SMALL_CASING, HEAVY_CASING, LIGHT_MAGAZINE_BODY, HEAVY_MAGAZINE_BODY, MAGAZINE_SPRING, MAGAZINE_FOLLOWER,
          SEALED_CANISTER_BODY, ACID_LINER, SHIELDING_BLANK, SHIELDING_LINER, SOFT_TIP_BLANK, NORMAL_TIP,
          ARMOR_PIERCING_BLANK, STRENGTHENED_AP_BLANK, ARMOR_PIERCING_TIP, HOLLOW_TIP, EXPLOSIVE_TIP,
          DENSE_CORE_BLANK, STRENGTHENED_DENSE_BLANK, STARPIERCER_TIP, INACTIVE_NULLPOINT_CORE, ACTIVE_NULLPOINT_CORE, NULLPOINT_TIP);

    private ArmoryIndustryItems() {
    }

    /** Force initialization BEFORE ArmoryItems.ITEMS is attached to the mod bus. */
    public static void register() {
    }
}
