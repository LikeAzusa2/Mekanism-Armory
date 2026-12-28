package dev.likeazusa2.mekanismarmory.client.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonPacket;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class HorizonRecall {
    public static final KeyMapping KEY = new KeyMapping("key.mekanismarmory.horizon_recall", GLFW.GLFW_KEY_H, "key.categories.gameplay");
    private static int held;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level.dimension() != HorizonTransit.LEVEL) {
            held = 0;
        } else if (mc.screen == null && KEY.isDown()) {
            if (held++ % 5 == 0) HorizonPacket.send("hold", BlockPos.ZERO);
        } else if (held != 0) {
            held = 0;
            HorizonPacket.send("stop", BlockPos.ZERO);
        }
    }
}
