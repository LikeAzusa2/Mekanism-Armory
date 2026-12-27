package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinks;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector4f;

/** One local waypoint. A different dimension only gets a text hint, never a world-space box. */
@EventBusSubscriber(modid=MekanismArmory.MOD_ID,value=Dist.CLIENT)
public final class PipeMarker {
    private record Target(String dimension,BlockPos pos,String kind,String name) {}
    private record Edge(BlockPos pos,int flow) {}
    private static final Edge[] edges=new Edge[WirelessLinks.LIMIT];
    private static int size,serial,wait,age;
    private static long token;
    private static Component legend;
    static boolean links=true;
    private static final int OUT=0xFF47DEF8, IN=0xFFFFB652, BOTH=0xFF74FFAC;

    static void session(long next) {
        token=next;
        resetLinks();
    }
    static void toggleLinks() {
        links=!links;
        resetLinks();
    }
    private static void resetLinks() {
        serial++;
        size=wait=age=0;
        legend=null;
    }

    public static void accept(CompoundTag data) {
        if (!links || !active() || token!=data.getLong("token") || serial!=data.getInt("request")) return;
        size=age=0;
        legend=null;
        if (!data.contains("links",Tag.TAG_LIST)) return;
        var list=data.getList("links",Tag.TAG_COMPOUND);
        int[] counts=new int[4];
        for (int i=0;i<Math.min(list.size(),edges.length);i++) {
            var tag=list.getCompound(i);
            int flow=tag.getByte("flow");
            if (flow<1 || flow>3) continue;
            edges[size++]=new Edge(BlockPos.of(tag.getLong("pos")),flow);
            counts[flow]++;
        }
        var line=Component.empty();
        String[] keys={"","link_out","link_in","link_both","link_remote","link_far","link_more"};
        int[] amounts={0,counts[1],counts[2],counts[3],data.getInt("remote"),data.getInt("distant"),data.getInt("extra")};
        for (int i=1;i<amounts.length;i++) {
            if (amounts[i]==0) continue;
            if (!line.getSiblings().isEmpty()) line.append("   ");
            int color=i==1?OUT:i==2?IN:i==3?BOTH:0xFFBDD0D7;
            line.append(ChannelBrowser.text(keys[i],amounts[i]).copy().withColor(color & 0xFFFFFF));
        }
        legend=line.getSiblings().isEmpty()?ChannelBrowser.text("no_links"):line;
    }
    private static Target target;
    private static int ticks;
    private static final Vector4f projected=new Vector4f();
    private static boolean visible;
    private static final int COLOR=0xFF6FFFE4;

    static boolean active() {return target!=null;}
    static boolean matches(String dim,BlockPos pos,String kind,String name) {
        return active() && target.pos.equals(pos) && target.dimension.equals(dim) && target.kind.equals(kind) && target.name.equals(name);
    }
    static void toggle(String dim,BlockPos pos,String kind,String name) {
        if (matches(dim,pos,kind,name)) clear();
        else {
            resetLinks();
            target=new Target(dim,pos,kind,name);
            ticks=1200;
            visible=false;
        }
    }
    static void clear() {target=null;visible=false;resetLinks();}

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {clear();}
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!active()) return;
        if (--ticks<=0) {clear();return;}
        if (!links || Minecraft.getInstance().isPaused()) return;
        if (++age>45) {size=0;legend=null;}
        if (wait--<=0) {
            PipelinePackets.links(target.pos,token,target.dimension,target.kind,target.name,serial);
            wait=19;
        }
    }

    private static boolean here(Minecraft mc) {
        return mc.level!=null && target.dimension.equals(mc.level.dimension().location().toString());
    }

    private static boolean matchesType(Minecraft mc,BlockPos pos) {
        var entity=mc.level.getBlockEntity(pos);
        return entity instanceof mekanism.common.tile.factory.TileEntityFactory<?> factory
              && factory.getBlockHolder().value() instanceof dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock
              || entity instanceof TileEntityTransmitter tile && ArmoryPipelines.kind(tile)!=null && target.kind.equals(ArmoryPipelines.kind(tile).id);
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (!active() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        visible=false;
        var mc=Minecraft.getInstance();
        if (!here(mc) || mc.options.hideGui || mc.screen!=null) return;
        var pos=target.pos;
        var eye=event.getCamera().getPosition();
        double x=pos.getX()+.5-eye.x,y=pos.getY()+.5-eye.y,z=pos.getZ()+.5-eye.z;
        projected.set((float)x,(float)y,(float)z,1).mul(event.getModelViewMatrix()).mul(event.getProjectionMatrix());
        visible=true;
        if (pos.distToCenterSqr(eye)>WirelessLinks.RANGE*WirelessLinks.RANGE || !mc.level.hasChunkAt(pos)
              || !matchesType(mc,pos)) return;
        var source=mc.renderBuffers().bufferSource();
        var lines=source.getBuffer(RenderType.lines());
        var pose=event.getPoseStack();
        LevelRenderer.renderLineBox(pose,lines,x-.53,y-.53,z-.53,x+.53,y+.53,z+.53,.26F,1F,.85F,1F);
        LevelRenderer.renderLineBox(pose,lines,x-.32,y-.32,z-.32,x+.32,y+.32,z+.32,.48F,1F,.96F,.85F);
        if (size>0) {
            float phase=(mc.level.getGameTime()%40+event.getPartialTick().getGameTimeDeltaPartialTick(false))/40F;
            for (int i=0;i<size;i++) {
                var edge=edges[i];
                if (mc.level.hasChunkAt(edge.pos) && matchesType(mc,edge.pos))
                    arc(pose,lines,edge,x,y,z,phase);
            }
        }
        source.endBatch(RenderType.lines());
    }

    private static void arc(PoseStack pose,VertexConsumer lines,Edge edge,double x,double y,double z,float phase) {
        int dx=edge.pos.getX()-target.pos.getX(),dy=edge.pos.getY()-target.pos.getY(),dz=edge.pos.getZ()-target.pos.getZ();
        int color=edge.flow==1?OUT:edge.flow==2?IN:BOTH;
        double lift=Math.min(2.4,Math.sqrt(dx*dx+dz*dz)*.18);
        double px=x,py=y,pz=z;
        for (int i=1;i<=12;i++) {
            double t=i/12.0;
            double nx=x+dx*t,ny=y+dy*t+4*lift*t*(1-t),nz=z+dz*t;
            segment(pose.last(),lines,px,py,pz,nx,ny,nz,color);
            px=nx;py=ny;pz=nz;
        }
        box(pose,lines,px,py,pz,.36,color);
        for (int direction=1;direction<=2;direction++) {
            if ((edge.flow & direction)==0) continue;
            double t=direction==1?phase:1-phase;
            double cx=x+dx*t,cy=y+dy*t+4*lift*t*(1-t),cz=z+dz*t;
            box(pose,lines,cx,cy,cz,.065,color);
            box(pose,lines,cx,cy,cz,.032,0xFFFFFFFF);
        }
    }

    private static void box(PoseStack pose,VertexConsumer lines,double x,double y,double z,double r,int color) {
        LevelRenderer.renderLineBox(pose,lines,x-r,y-r,z-r,x+r,y+r,z+r,
              (color>>16&255)/255F,(color>>8&255)/255F,(color&255)/255F,1F);
    }

    private static void segment(PoseStack.Pose pose,VertexConsumer lines,double x,double y,double z,
          double a,double b,double c,int color) {
        float dx=(float)(a-x),dy=(float)(b-y),dz=(float)(c-z);
        float len=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
        if (len<1e-6F) return;
        dx/=len;dy/=len;dz/=len;
        lines.addVertex(pose,(float)x,(float)y,(float)z).setColor(color).setNormal(pose,dx,dy,dz);
        lines.addVertex(pose,(float)a,(float)b,(float)c).setColor(color).setNormal(pose,dx,dy,dz);
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        if (!active()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.options.hideGui || mc.screen!=null) return;
        var g=event.getGuiGraphics();
        int w=g.guiWidth(),h=g.guiHeight();
        String label=ChannelBrowser.dimension(target.dimension)+"  "+target.pos.toShortString();
        if (here(mc)) {
            int distance=(int)Math.round(Math.sqrt(target.pos.distToCenterSqr(mc.player.position())));
            label+="  ·  "+distance+" m";
            if (visible) {
                float depth=Math.max(.01F,projected.w);
                float px=projected.x/depth, py=projected.y/depth;
                if (projected.w<=0) {px=px>=0?1:-1;py=0;}
                int cx=Math.clamp((int)((1+px)*.5*w),11,w-11);
                int cy=Math.clamp((int)((1-py)*.5*h),legend==null?30:44,h-12);
                for(int dx:new int[]{-1,1})for(int dy:new int[]{-1,1}) {
                    int x=cx+dx*8,y=cy+dy*8;
                    g.fill(x,y,x-dx*5,y-dy*2,COLOR);
                    g.fill(x,y,x-dx*2,y-dy*5,COLOR);
                }
            }
        }
        label=mc.font.plainSubstrByWidth(label,w-24);
        int half=mc.font.width(label)/2;
        if (legend!=null) half=Math.max(half,Math.min(w-16,mc.font.width(legend))/2);
        g.fill(w/2-half-6,5,w/2+half+6,legend==null?21:35,0xCE0A161A);
        g.drawCenteredString(mc.font,label,w/2,9,COLOR);
        if (legend!=null) {
            var line=mc.font.substrByWidth(legend,w-16);
            int width=mc.font.width(line);
            g.drawString(mc.font,net.minecraft.locale.Language.getInstance().getVisualOrder(line),w/2-width/2,23,0xFFBDD0D7,false);
        }
    }
}
