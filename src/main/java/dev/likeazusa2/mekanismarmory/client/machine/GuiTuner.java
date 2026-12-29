package dev.likeazusa2.mekanismarmory.client.machine;

import static dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineTuner.*;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import java.util.Arrays;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.RadioButton;
import mekanism.common.MekanismLang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** Portable presets. The server retains the actual clipboard, including filters and relative positions. */
public final class GuiTuner extends Screen {
    private static final int W=254, H=224, GREEN=0xFF50F8AC;
    private static final String[] DISPLAY={"follow","show","hide","near"};
    private final CompoundTag data;
    private int x,y,selected;

    public GuiTuner(CompoundTag data) {
        super(Component.translatable("item.mekanismarmory.pipeline_tuner"));
        this.data=data;
        for(int i=0;i<4;i++)if(!data.contains("s"+i)){
            var preset=new CompoundTag();
            preset.putInt("enabled",1);
            data.put("s"+i,preset);
        }
    }

    public static void receive(String action,CompoundTag msg) {
        switch(action){
            case "tuner" -> Minecraft.getInstance().setScreen(new GuiTuner(msg));
            case "tBegin","tSet","tUndo" -> PipelineVisuals.batch(action,msg.getLongArray("points"),msg.getIntArray("values"));
            case "tMark","tClear" -> TunerOverlay.mark(action,msg);
            case "tRead" -> {
                msg.putIntArray("values",Arrays.stream(msg.getLongArray("points")).mapToInt(PipelineVisuals::read).toArray());
                msg.remove("points");
                send("tVisual",msg);
            }
        }
    }
    private static void send(String action,CompoundTag msg){
        PacketDistributor.sendToServer(new PipelinePackets(BlockPos.ZERO,Direction.UP,action,msg));
    }
    private void submit(boolean undo){
        data.putBoolean("undo",undo);
        send("tEdit",data);
        onClose();
    }
    private GuiPipelineButton button(int a,int b,int w,Component text,Runnable run){
        return addRenderableWidget(new GuiPipelineButton(x+a,y+b,w,17,text,run));
    }
    private boolean included(int i){return (slot(data).getInt("mask")&1<<i)!=0;}
    private void changeMode(int mode){
        data.putInt("mode",mode);
        if(mode==COPY && slot(data).getInt("mask")==0)slot(data).putInt("mask",ALL_SETTINGS);
        if(mode==PASTE && slot(data).getBoolean("layout"))data.putInt("scope",AREA);
        if(mode==PASTE && slot(data).getInt("mask")==0)slot(data).putInt("mask",slot(data).getInt("copied"));
        rebuildWidgets();
    }
    private void set(int value){
        var s=slot(data);
        s.putInt(KEYS[selected],value);
        s.putInt("mask",s.getInt("mask")|1<<selected);
    }
    private void radio(int a,int b,Component text,boolean negative,Runnable action){
        addRenderableWidget(new GuiPipelineButton(x+a,y+b,60,13,text,action){
            @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta){
                boolean on=included(selected)!=negative;
                g.blit(RadioButton.RADIO,getX(),getY()+2,on?(negative?8F:0F):isHoveredOrFocused()?8F:0F,on?8F:0F,8,8,16,16);
                g.drawString(font,text,getX()+11,getY()+2,GREEN,false);
            }
        });
    }
    private EditBox field(int a,int b,int w,Component label,int limit){
        var box=addRenderableWidget(new EditBox(font,x+a,y+b,w,15,label));
        box.setMaxLength(limit);
        box.setTextColor(GREEN);
        return box;
    }
    @Override protected void init(){
        x=(width-W)/2;y=(height-H)/2;
        int mode=data.getInt("mode");
        var s=slot(data);
        if(data.getBoolean("wheel")){
            for(int i=0;i<5;i++){
                int n=i;
                double angle=i*Math.PI*2/5;
                button(96+(int)(81*Math.sin(angle)),99-(int)(63*Math.cos(angle)),62,tr("m"+i),()->{
                    changeMode(n);submit(false);
                }).accent(i==mode?GREEN:0);
            }
            button(96,99,62,tr("r"+data.getInt("scope")),this::cycleScope);
            return;
        }
        for(int i=0;i<KEYS.length;i++){
            int n=i;
            addRenderableWidget(new GuiPipelineButton(x+9,y+20+i*16,97,16,tr(KEYS[i]),()->{
                selected=n;rebuildWidgets();
            }){
                @Override public void onClick(double mx,double my){
                    if(mx-getX()<15)s.putInt("mask",s.getInt("mask")^(1<<n));
                    super.onClick(mx,my);
                }
                @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta){
                    int l=getX(),t=getY();
                    if(selected==n || isHoveredOrFocused())g.fill(l,t,l+97,t+16,selected==n?0x80536F78:0x50475960);
                    g.blit(RadioButton.RADIO,l+4,t+4,0F,included(n)?8F:0F,8,8,16,16);
                    g.drawString(font,getMessage(),l+16,t+4,included(n)?GREEN:0xFFC1C1C1,false);
                }
            });
        }
        for(int i=0;i<2;i++){
            boolean on=i==0;
            radio(120+61*i,53,on?MekanismLang.TRUE.translate():MekanismLang.FALSE.translate(),!on,()->{
                int bit=1<<selected;
                s.putInt("mask",on?s.getInt("mask")|bit:s.getInt("mask")&~bit);
                rebuildWidgets();
            });
        }
        int value=s.getInt(KEYS[selected]);
        if(mode==EDIT && (selected==1 || selected==3)){
            var f=field(121,82,116,tr(KEYS[selected]),10);
            f.setFilter(v->v.matches("[0-9]{0,10}") && (v.isEmpty() || Long.parseLong(v)<=(selected==1?64:Integer.MAX_VALUE)));
            f.setValue(""+value);
            f.setResponder(v->set(v.isEmpty()?0:Integer.parseInt(v)));
        }else if(mode==EDIT && selected!=6){
            int count=switch(selected){case 2->7;case 5->6;case 7->2;default->4;};
            button(119,81,16,Component.literal("<"),()->{set((value+count-1)%count);rebuildWidgets();});
            button(221,81,16,Component.literal(">"),()->{set((value+1)%count);rebuildWidgets();});
        }
        for(int i=0;i<4;i++){
            int n=i;
            var preset=data.getCompound("s"+i);
            var btn=button(7+i*21,153,20,Component.literal(""+(i+1)),()->{
                data.putInt("slot",n);
                if(mode==PASTE && preset.getBoolean("layout"))data.putInt("scope",AREA);
                rebuildWidgets();
            }).accent(i==data.getInt("slot")?GREEN:0);
            btn.setTooltip(Tooltip.create(Component.literal(preset.getString("name")+" ").append(tr("count",preset.getInt("count")))));
        }
        var name=field(94,154,102,tr("name"),20);
        name.setValue(s.getString("name"));name.setHint(tr("name"));name.setResponder(v->s.putString("name",v));
        button(199,153,48,tr("undo"),()->submit(true));
        for(int i=0;i<5;i++){
            int n=i;
            button(7+i*48,173,47,tr("m"+i),()->changeMode(n)).accent(mode==i?GREEN:0)
                .setTooltip(Tooltip.create(tr("help"+i)));
        }
        button(7,195,66,tr("r"+data.getInt("scope")),this::cycleScope).setTooltip(Tooltip.create(tr("range")));
        button(75,195,42,Component.literal((data.getInt("rotation")*90)+"°"),()->{
            data.putInt("rotation",(data.getInt("rotation")+1)%4);rebuildWidgets();
        }).setTooltip(Tooltip.create(tr("rotate")));
        button(119,195,50,tr("mirror"),()->{
            data.putBoolean("mirror",!data.getBoolean("mirror"));rebuildWidgets();
        }).accent(data.getBoolean("mirror")?GREEN:0);
        button(174,195,73,Component.translatable("gui.done"),()->submit(false));
    }
    private void cycleScope(){
        data.putInt("scope",(data.getInt("scope")+1)%4);rebuildWidgets();
    }
    private Component value(int v){
        return switch(selected){
            case 0 -> Component.translatable("gui.mekanismarmory.pipeline.display."+DISPLAY[v]);
            case 2,4,5 -> Component.translatable("gui.mekanismarmory.pipe."+(selected==2?"strategy":selected==4?"rs":"mode")+"."+v);
            case 7 -> v==1?MekanismLang.TRUE.translate():MekanismLang.FALSE.translate();
            default -> Component.empty();
        };
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt){
        super.renderBackground(g,mx,my,dt);
        if(data.getBoolean("wheel"))return;
        GuiUtils.renderBackgroundTexture(g,GuiMekanism.BASE_BACKGROUND,4,4,x,y,W,H,256,256);
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,x+7,y+18,101,132,256,256);
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,x+111,y+18,136,132,256,256);
        g.drawString(font,title,x+8,y+6,0x404040,false);
        var s=slot(data);
        var count=tr("count",s.getInt("count"));
        g.drawString(font,count,x+245-font.width(count),y+6,0x404040,false);
        g.drawString(font,tr(KEYS[selected]),x+119,y+26,GREEN,false);
        g.drawString(font,tr("include"),x+119,y+42,GREEN,false);
        int mode=data.getInt("mode");
        if(mode==EDIT){
            if(selected!=6)g.drawString(font,tr("setting"),x+119,y+70,GREEN,false);
            var value=value(s.getInt(KEYS[selected]));
            g.drawString(font,value,x+178-font.width(value)/2,y+85,GREEN,false);
            g.drawWordWrap(font,tr("h"+selected),x+119,y+(selected==6?74:104),121,0xFFB3BFC0);
        }else{
            var message=mode==PASTE && (s.getInt("copied")&1<<selected)==0?tr("missing"):tr("help"+mode);
            if(mode==PASTE && s.getBoolean("layout") && data.getInt("scope")!=AREA)message=tr("layout");
            g.drawWordWrap(font,message,x+119,y+75,121,0xFFB3BFC0);
        }
    }
    @Override public boolean isPauseScreen(){return false;}
}
