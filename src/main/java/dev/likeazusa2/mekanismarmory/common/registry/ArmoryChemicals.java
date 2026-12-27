package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import mekanism.api.chemical.Chemical;
import mekanism.common.registration.impl.ChemicalDeferredRegister;
import mekanism.common.registration.impl.DeferredChemical;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.Item;

public final class ArmoryChemicals {
    public static final ItemRegistryObject<Item> DARK_MATTER_SEED =
          ArmoryItems.ITEMS.registerUnburnable("dark_matter_seed");
    public static final ChemicalDeferredRegister CHEMICALS = new ChemicalDeferredRegister(MekanismArmory.MOD_ID);
    public static final DeferredChemical<Chemical> DARK_MATTER = CHEMICALS.register("dark_matter", 0x453060);
    public static final DeferredChemical<Chemical> RADIANCE = CHEMICALS.registerInfuse("radiance", 0xFFEA92);
    public static final DeferredChemical<Chemical> RESONANCE = CHEMICALS.registerInfuse("resonance", 0x50D9A0);
    public static final DeferredChemical<Chemical> PHASE = CHEMICALS.registerInfuse("phase", 0x6D9CFF);
    public static final DeferredChemical<Chemical> SINGULARITY = CHEMICALS.registerInfuse("singularity", 0x8258C1);

    private ArmoryChemicals() { }
}
