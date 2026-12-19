package dev.likeazusa2.mekanismarmory.client.pistol;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.common.item.PistolMagazineItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class PistolModels {
    private enum Part {
        BODY, BASE, CARTRIDGE, SIGNAL_1, SIGNAL_2, SIGNAL_3, GLOW, BAR_1, BAR_2, BAR_3, BAR_4;

        final ModelResourceLocation id = ModelResourceLocation.standalone(MekanismArmory.id(
              "item/meka_pistol_parts/" + name().toLowerCase(Locale.ROOT)));
    }

    private static final ModelResourceLocation PULSE = ModelResourceLocation.inventory(MekanismArmory.id("round_star_pulse"));
    private static final Part[] LIGHTS = {Part.SIGNAL_1, Part.SIGNAL_2, Part.SIGNAL_3};
    private static final Part[] BARS = {Part.BAR_1, Part.BAR_2, Part.BAR_3, Part.BAR_4};

    private PistolModels() {
    }

    @SubscribeEvent
    public static void additional(ModelEvent.RegisterAdditional event) {
        for (Part part : Part.values()) event.register(part.id);
    }

    @SubscribeEvent
    public static void entities(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ArmoryPistolItems.PULSE.get(), StarPulseRenderer::new);
    }

    @SubscribeEvent
    public static void extensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() { return Renderer.INSTANCE; }
        }, ArmoryPistolItems.MEKA_PISTOL.get(), ArmoryPistolItems.STAR_MAGAZINE.get());
    }

    private static final class Renderer extends BlockEntityWithoutLevelRenderer {
        private static final Renderer INSTANCE = new Renderer();

        private Renderer() {
            super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
              int light, int overlay) {
            if (stack.getItem() instanceof PistolMagazineItem) {
                pose.pushPose();
                try {
                    pose.translate(0, 3.1 / 16, -3.1 / 16);
                    magazine(stack, pose, buffers, light, overlay, true, PistolState.rounds(stack));
                } finally {
                    pose.popPose();
                }
            } else {
                drawPistol(stack, context, pose, buffers, light, overlay, null, null);
            }
        }
    }

    static void drawPistol(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
          int light, int overlay, @Nullable AbstractClientPlayer owner, @Nullable PistolAnimation anim) {
        part(Part.BODY, stack, pose, buffers, light, overlay);
        boolean preview = context == ItemDisplayContext.GUI;
        boolean energized = anim != null && anim.scan() > .01F;
        part(Part.GLOW, stack, pose, buffers, preview || energized ? LightTexture.FULL_BRIGHT : light, overlay);
        int mask = preview ? 7 : anim == null ? 0 : anim.lights();
        // The physical display has three lamps. Saturate it when the hologram uses higher slots.
        if (mask > 7) mask = (1 << Math.min(LIGHTS.length, Integer.bitCount(mask))) - 1;
        for (int i = 0; i < LIGHTS.length; i++) {
            if ((mask & 1 << i) != 0) part(LIGHTS[i], stack, pose, buffers, LightTexture.FULL_BRIGHT, overlay);
        }
        if (preview || (anim == null ? stack.has(PistolState.LOADED) : anim.showBase())) {
            pose.pushPose();
            try {
                boolean pulled = anim != null && anim.pull() > 0;
                if (pulled) {
                    var offset = anim.magazineOffset(context.firstPerson());
                    pose.translate(offset.x, offset.y, offset.z);
                }
                magazine(stack, pose, buffers, light, overlay, pulled, anim == null ? PistolState.rounds(stack) : anim.rounds());
                if (pulled && anim.count() > 0) feedPulses(stack, pose, buffers, light, overlay, anim);
            } finally {
                pose.popPose();
            }
        }
        if (owner != null) {
            if (context.firstPerson() && !Minecraft.getInstance().options.hideGui) readout(stack, pose, buffers, anim);
            WeaponMuzzleEffects.render(owner.getUUID(), WeaponMuzzle.Kind.PISTOL, context, pose, buffers);
        }
    }

    private static void feedPulses(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, int overlay,
          PistolAnimation anim) {
        // Reuse the baked P01 item. The magazine transform is already applied in either view.
        int newest = (int) Math.floor(anim.feed());
        for (int i = Math.max(0, newest - 1); i <= Math.min(newest, anim.count() - 1); i++) {
            float t = anim.flight(i);
            if (t <= 0 || t >= 1) continue;
            pose.pushPose();
            try {
                pose.translate(.5F, .5F, .5F);
                pose.mulPose(anim.pulseTransform(t));
                pose.translate(-.5F, -.5F, -.5F);
                drawPulse(stack, pose, buffers, light, overlay);
            } finally {
                pose.popPose();
            }
        }
    }

    static void drawPulse(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        mc.getItemRenderer().renderModelLists(mc.getModelManager().getModel(PULSE), stack, light, overlay,
              pose, buffers.getBuffer(Sheets.translucentItemSheet()));
    }

    private static void readout(ItemStack stack, PoseStack pose, MultiBufferSource buffers, PistolAnimation anim) {
        Font font = Minecraft.getInstance().font;
        int n = PistolState.rounds(stack);
        String text = anim.reloading() || !stack.has(PistolState.LOADED) ? "--" : n < 10 ? "0" + n : Integer.toString(n);
        pose.pushPose();
        try {
            pose.translate(.5, .5 + 3.28 / 16, .5 + 4.919 / 16);
            pose.scale(.0059F, -.0059F, .0059F);
            font.drawInBatch(text, -font.width(text) * .5F, 0, n > 2 ? 0xFFB4FFF8 : 0xFFFFBA54, false,
                  pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        } finally {
            pose.popPose();
        }
    }

    private static void magazine(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, int overlay,
                                 boolean exposed, int rounds) {
        part(Part.BASE, stack, pose, buffers, light, overlay);
        if (!exposed) return;
        part(Part.CARTRIDGE, stack, pose, buffers, light, overlay);
        for (int i = 0; i < PistolState.litBars(rounds); i++) {
            part(BARS[i], stack, pose, buffers, LightTexture.FULL_BRIGHT, overlay);
        }
    }

    private static void part(Part part, ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        mc.getItemRenderer().renderModelLists(mc.getModelManager().getModel(part.id), stack, light, overlay, pose,
              buffers.getBuffer(Sheets.translucentItemSheet()));
    }
}
