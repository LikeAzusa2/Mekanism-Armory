package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

public final class SniperClientExtensions implements IClientItemExtensions {
    public static final SniperClientExtensions INSTANCE = new SniperClientExtensions();
    private SniperClientExtensions() { }
    @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() { return SniperRenderer.get(); }
    @Override public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack,
          float partialTick, float equip, float swing) {
        SniperView.applyFirstPerson(pose, player, stack, arm, partialTick);
        return true;
    }
}
