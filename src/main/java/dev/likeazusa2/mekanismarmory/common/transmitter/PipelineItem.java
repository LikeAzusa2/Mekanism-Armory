package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.List;
import mekanism.api.text.EnumColor;
import mekanism.common.MekanismLang;
import mekanism.common.block.transmitter.BlockTransmitter;
import mekanism.common.item.block.ItemBlockTooltip;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.tier.ConductorTier;
import mekanism.common.tier.TransporterTier;
import mekanism.common.util.UnitDisplayUtils;
import mekanism.common.util.text.EnergyDisplay;
import mekanism.common.util.text.TextUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

final class PipelineItem<T extends TileEntityTransmitter> extends ItemBlockTooltip<BlockTransmitter<T>> {
    final PipelineTier tier;
    final Kind kind;

    PipelineItem(BlockTransmitter<T> block, Properties properties, Kind kind, PipelineTier tier) {
        super(block, true, properties);
        this.tier = tier;
        this.kind = kind;
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable(getDescriptionId(stack)).withColor(tier.color);
    }

    @Override
    protected void addDetails(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        // The details key is already down. Use Mekanism's transfer list for this family.
        kind.ultimate().asItem().appendHoverText(stack, context, tooltip, flag);
    }

    @Override
    protected void addStats(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.addStats(stack, context, tooltip, flag);
        if (!PipelineTier.SPEC.isLoaded()) return;
        switch (kind) {
            case UNIVERSAL_CABLE -> stat(tooltip, MekanismLang.CAPACITY_PER_TICK, EnergyDisplay.of(tier.energy.get()));
            case MECHANICAL_PIPE -> {
                stat(tooltip, MekanismLang.CAPACITY_MB_PER_TICK, TextUtils.format(tier.fluid.get()));
                stat(tooltip, MekanismLang.PUMP_RATE_MB, TextUtils.format(tier.fluidPull.get()));
            }
            case PRESSURIZED_TUBE -> {
                stat(tooltip, MekanismLang.CAPACITY_MB_PER_TICK, TextUtils.format(tier.chemical.get()));
                stat(tooltip, MekanismLang.PUMP_RATE_MB, TextUtils.format(tier.chemicalPull.get()));
            }
            case LOGISTICAL_TRANSPORTER -> {
                float rate = Math.max(context.tickRate(), 1F);
                float speed = tier.speed.get() / (100F / rate);
                float pull = TransporterTier.ULTIMATE.getPullAmount() * rate / tier.interval.get();
                stat(tooltip, MekanismLang.SPEED, UnitDisplayUtils.roundDecimals(speed));
                stat(tooltip, MekanismLang.PUMP_RATE, UnitDisplayUtils.roundDecimals(pull));
            }
            case THERMODYNAMIC_CONDUCTOR -> {
                stat(tooltip, MekanismLang.CONDUCTION, ConductorTier.ULTIMATE.getInverseConduction());
                stat(tooltip, MekanismLang.INSULATION, tier.insulation.get().doubleValue());
                stat(tooltip, MekanismLang.HEAT_CAPACITY, ConductorTier.ULTIMATE.getHeatCapacity());
            }
        }
    }

    private static void stat(List<Component> tooltip, MekanismLang label, Object value) {
        tooltip.add(label.translateColored(EnumColor.INDIGO, EnumColor.GRAY, value));
    }
}
