package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineTuner;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import static dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineTuner.tr;

@EventBusSubscriber(modid=MekanismArmory.MOD_ID,value=Dist.CLIENT)
public final class TunerOverlay {
    private static final int[] COLORS={0x55BAFF,0x49FFAA,0xFFBD46,0xFF5656};
    private static final long[][] points=new long[4][];
    private static ClientLevel world;
    private static long expiry;
    private static CustomData last;
    private static Component caption;

    static void mark(String action,CompoundTag data){
        if(action.equals("tClear")){
            Arrays.fill(points,null);
            world=null;
        }else{
            world=Minecraft.getInstance().level;
            points[data.getInt("color")]=data.getLongArray("points");
            expiry=world.getGameTime()+400;
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();
        if(world!=null && (mc.level!=world || world.getGameTime()>expiry || mc.player==null
              || !mc.player.isHolding(s->s.getItem() instanceof PipelineTuner)))mark("tClear",null);
        if(mc.player==null)last=null;
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event){
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || mc.player==null || mc.options.hideGui)return;
        var tool=mc.player.getMainHandItem();
        if(!(tool.getItem() instanceof PipelineTuner))tool=mc.player.getOffhandItem();
        if(!(tool.getItem() instanceof PipelineTuner))return;
        var tag=tool.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
        if(tag!=last){
            last=tag;
            var data=PipelineTuner.settings(tool);
            String name=PipelineTuner.slot(data).getString("name");
            caption=tr("status",tr("m"+data.getInt("mode")),tr("r"+data.getInt("scope")),
                  name.isBlank()?data.getInt("slot")+1:name);
        }
        event.getGuiGraphics().drawString(mc.font,caption,6,6,0xFF73F7C6);
    }

    @SubscribeEvent public static void preview(RenderLevelStageEvent e){
        if(world==null || e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES)return;
        var mc=Minecraft.getInstance();
        if(mc.level!=world || mc.options.hideGui)return;
        var eye=e.getCamera().getPosition();
        var buffers=mc.renderBuffers().bufferSource();
        var lines=buffers.getBuffer(RenderType.lines());
        int left=128;
        for(int i=3;i>=0 && left>0;i--){
            if(points[i]==null)continue;
            int c=COLORS[i];
            for(long point:points[i]){
                double x=BlockPos.getX(point)-eye.x,y=BlockPos.getY(point)-eye.y,z=BlockPos.getZ(point)-eye.z;
                if(x*x+y*y+z*z>32*32)continue;
                LevelRenderer.renderLineBox(e.getPoseStack(),lines,x+.14,y+.14,z+.14,x+.86,y+.86,z+.86,
                      (c>>16)/255F,(c>>8&255)/255F,(c&255)/255F,.85F);
                if(--left==0)break;
            }
        }
        buffers.endBatch(RenderType.lines());
    }
}
