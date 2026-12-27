package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.List;
import mekanism.common.block.transmitter.BlockTransmitter;
import mekanism.common.item.block.ItemBlockTooltip;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

final class PipelineItem<T extends TileEntityTransmitter> extends ItemBlockTooltip<BlockTransmitter<T>> {
    final PipelineTier tier;
    final Kind kind;

    PipelineItem(BlockTransmitter<T> block, Properties properties, Kind kind, PipelineTier tier) {
        super(block, properties);
        this.tier = tier;
        this.kind = kind;
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable(getDescriptionId(stack)).withColor(tier.color);
    }

    @Override
    protected void addStats(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.addStats(stack, context, tooltip, flag);
        if (!PipelineTier.SPEC.isLoaded()) return;
        Object[] stats = switch (kind) {
            case UNIVERSAL_CABLE -> new Object[]{EnergyDisplay.of(tier.energy.get()).getTextComponent()};
            case MECHANICAL_PIPE -> new Object[]{tier.fluid.get(), tier.fluidPull.get()};
            case PRESSURIZED_TUBE -> new Object[]{tier.chemical.get(), tier.chemicalPull.get()};
            case LOGISTICAL_TRANSPORTER -> new Object[]{tier.speed.get(), tier.interval.get()};
            case THERMODYNAMIC_CONDUCTOR -> new Object[]{tier.insulation.get()};
        };
        tooltip.add(Component.translatable("tooltip.mekanismarmory." + kind.id, stats).withStyle(ChatFormatting.GRAY));
        if (tier == PipelineTier.PHASE || tier == PipelineTier.SINGULARITY) {
            tooltip.add(Component.translatable(tier == PipelineTier.PHASE ? "tooltip.mekanismarmory.wireless_phase"
                  : "tooltip.mekanismarmory.wireless_singularity").withColor(tier.color));
        }
    }
}
