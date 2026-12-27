package dev.likeazusa2.mekanismarmory.common.factory;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Collections;
import mekanism.api.Upgrade;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.block.attribute.AttributeUpgradeSupport;
import mekanism.common.block.attribute.AttributeUpgradeable;
import mekanism.common.content.blocktype.BlockType;
import mekanism.common.tile.base.TileEntityMekanism;
import net.neoforged.fml.ModList;

public final class FactoryStacking {
    public static final Upgrade STACK = ModList.get().isLoaded("mekanism_extras")
          ? Arrays.stream(Upgrade.values()).filter(u -> u.name().equals("STACK")).findFirst().orElse(null) : null;

    private FactoryStacking() {}

    public interface Storage {
        void armory$capacity(int capacity);
        int armory$capacity();
    }

    public static void configure(BlockType type) {
        // Both installers decide eligibility from the attribute, before serializing the old tile.
        for (var attribute : List.copyOf(type.getAll())) {
            if (attribute instanceof AttributeUpgradeable ||
                  attribute.getClass().getName().equals("com.jerry.mekextras.common.block.attribute.ExtraAttributeUpgradeable")) {
                type.remove(attribute.getClass());
            }
        }
        if (STACK != null) {
            var supported = EnumSet.copyOf(type.get(AttributeUpgradeSupport.class).supportedUpgrades());
            supported.add(STACK);
            type.add(new AttributeUpgradeSupport(Collections.unmodifiableSet(supported)));
        }
    }

    public static int count(TileEntityMekanism tile) {
        return STACK == null ? 0 : Math.clamp(tile.getComponent().getUpgrades(STACK), 0, 8);
    }

    public static int capacity(ArmoryFactories.Rank rank) {
        return STACK == null ? 64 : 512 << rank.ordinal();
    }

    public static int scale(ArmoryFactories.Rank rank) {
        return STACK == null ? 1 : capacity(rank);
    }

    public static int limit(int normal, int capacity) {
        return normal == 64 && capacity > normal ? capacity : normal;
    }

    public static void expand(IInventorySlot slot, ArmoryFactories.Rank rank) {
        if (STACK != null && slot instanceof Storage storage) storage.armory$capacity(capacity(rank));
    }
}
