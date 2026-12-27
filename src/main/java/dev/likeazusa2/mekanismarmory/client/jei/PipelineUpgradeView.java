package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

public record PipelineUpgradeView(Item previous, Item installer, Item output) implements UpgradeCategory.View {
    static final List<PipelineUpgradeView> UPGRADES = createUpgrades();
    static final Codec<PipelineUpgradeView> CODEC = ResourceLocation.CODEC.comapFlatMap(id -> UPGRADES.stream()
          .filter(view -> view.id().equals(id)).findFirst().map(DataResult::success)
          .orElseGet(() -> DataResult.error(() -> "Unknown pipeline upgrade: " + id)), PipelineUpgradeView::id);

    private static List<PipelineUpgradeView> createUpgrades() {
        List<PipelineUpgradeView> upgrades = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            for (PipelineTier tier : PipelineTier.values()) {
                upgrades.add(new PipelineUpgradeView(kind.previous(tier).asItem(), tier.alloy.get(), kind.block(tier).asItem()));
            }
        }
        return List.copyOf(upgrades);
    }

    @Override
    public ResourceLocation id() {
        return MekanismArmory.id("jei/pipeline_upgrade/" + BuiltInRegistries.ITEM.getKey(output).getPath());
    }
}
