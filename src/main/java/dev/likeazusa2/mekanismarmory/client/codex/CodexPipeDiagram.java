package dev.likeazusa2.mekanismarmory.client.codex;

import java.util.List;
import java.util.function.Function;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Illustrative states only. All coordinates are local to the terminal, with no world or network lookups. */
final class CodexPipeDiagram {
    private static final int INK=0xFF10191B, LINE=0xFF405357, WHITE=0xFFE4E8E6, GREY=0xFF9CADAC;
    private static final int BLUE=0xFF55BAFF, GREEN=0xFF49FFAA, GOLD=0xFFFFBD46, RED=0xFFFF5656;
    private static final int[] STATUS={BLUE,GREEN,GOLD,RED};
    private static final String[] LEGEND={"source","ready","skip","denied"};
    private final ItemStack chest=new ItemStack(Items.CHEST), barrel=new ItemStack(Items.BARREL);
    private final ItemStack stone=new ItemStack(Items.COBBLESTONE), iron=new ItemStack(Items.IRON_INGOT),
          gold=new ItemStack(Items.GOLD_INGOT);
    private final Function<String,ItemStack> icon;
    private final Font font;

    CodexPipeDiagram(Font font,Function<String,ItemStack> icon){
        this.font=font;
        this.icon=icon;
    }

    static String text(String key){
        return I18n.get("codex.mekanismarmory.ui.diagram."+key);
    }

    static List<String> options(String topic){
        return switch(topic){
            case "hide" -> List.of("shown","hidden");
            case "buffer" -> List.of("queue","off");
            case "copy" -> List.of("single","brush");
            case "area" -> List.of("original","turn","mirror");
            case "ports" -> List.of("pull","push");
            case "round" -> List.of("first","second");
            case "filter" -> List.of("iron","gold");
            default -> List.of();
        };
    }

    private void centered(GuiGraphics g,String key,int x,int y,int color){
        String s=text(key);
        g.drawString(font,s,x-font.width(s)/2,y,color,false);
    }

    private static void frame(GuiGraphics g,int x,int y,int w,int h,int color){
        g.fill(x,y,x+w,y+h,color);
        g.fill(x+1,y+1,x+w-1,y+h-1,INK);
    }

    private static void arrow(GuiGraphics g,int x,int y,int color){
        for(int i=0;i<=3;i++)g.fill(x-i,y-i,x-i+1,y+i+1,color);
    }

    private static void path(GuiGraphics g,int x,int end,int y,int color){
        g.fill(x,y-2,end,y+3,LINE);
        g.fill(x,y-1,end,y+2,INK);
        g.fill(x,y,end,y+1,color);
        arrow(g,end,y,color);
    }

    private static void spark(GuiGraphics g,int x,int y,int color){
        g.fill(x-2,y-2,x+3,y+3,0x45000000|(color&0xFFFFFF));
        g.fill(x-1,y-1,x+2,y+2,color);
    }

    void draw(GuiGraphics g,String topic,int option,long time){
        g.pose().pushPose();
        g.pose().translate(7,37,0);
        frame(g,0,0,150,71,LINE);
        for(int x=5;x<149;x+=10)for(int y=5;y<70;y+=10)g.fill(x,y,x+1,y+1,0xFF203031);
        int phase=(int)(time/24%96);
        switch(topic){
            case "hide" -> water(g,option==1,phase);
            case "buffer" -> buffer(g,option==1);
            case "copy" -> copy(g,option==1);
            case "area" -> area(g,option);
            case "undo" -> legend(g);
            case "ports","round","filter" -> route(g,topic,option==1,phase);
        }
        g.pose().popPose();
    }

    private void water(GuiGraphics g,boolean hidden,int phase){
        centered(g,"pump",24,6,WHITE);
        centered(g,"tank",125,6,WHITE);
        g.renderItem(icon.apply("industrial_electric_pump"),9,24);
        g.renderItem(icon.apply("radiant_fluid_tank"),116,24);
        frame(g,134,21,6,22,GREY);
        g.fill(135,40-phase/6,139,42,BLUE);
        frame(g,27,27,79,11,GREY);
        if(!hidden)g.fill(28,29,105,36,0xFF2773BC);
        for(int x=41;x<106;x+=25){
            g.fill(x,26,x+3,39,LINE);
            g.fill(x+1,26,x+2,39,GREY);
        }
        arrow(g,114,32,GREEN);
        for(int x=29;x<=103;x+=5)g.fill(x,21,x+2,22,LINE);
        arrow(g,106,21,GREEN);
        spark(g,30+phase*73/96,21,GREEN);
        if(!hidden)spark(g,30+phase*73/96,32,WHITE);
        centered(g,hidden?"flowHidden":"flowShown",75,54,hidden?GREEN:BLUE);
    }

    private void buffer(GuiGraphics g,boolean off){
        centered(g,"supply",22,6,WHITE);
        centered(g,"full",121,6,GOLD);
        g.renderItem(chest,7,24);
        frame(g,29,22,20,20,off?GOLD:GREEN);
        g.renderItem(icon.apply("phase_logistical_transporter"),31,24);
        path(g,49,62,32,off?LINE:GREEN);
        for(int i=0;i<2;i++){
            int x=65+i*20;
            frame(g,x,23,18,18,LINE);
            if(!off)g.renderItem(iron,x+1,24);
        }
        if(off)g.renderItem(iron,12,34);
        g.fill(108,31,118,33,RED);
        g.fill(116,26,118,39,RED);
        g.renderItem(icon.apply("radiant_smelting_factory"),124,24);
        centered(g,off?"kept":"queued",75,54,off?GOLD:GREEN);
    }

    private void copy(GuiGraphics g,boolean brush){
        centered(g,"source",21,6,BLUE);
        centered(g,"paste",99,6,GREEN);
        path(g,36,53,32,GREEN);
        for(int i=0;i<4;i++){
            int x=i==0?21:37+i*29;
            int color=i==0?BLUE:i==1||brush?GREEN:LINE;
            frame(g,x-11,21,22,22,color);
            g.renderItem(icon.apply("phase_logistical_transporter"),x-8,24);
            g.drawCenteredString(font,i<2||brush?"8":"64",x,46,color==LINE?GREY:color);
        }
        centered(g,"rate",75,59,GREY);
    }

    private void area(GuiGraphics g,int option){
        centered(g,"source",32,5,BLUE);
        centered(g,"paste",118,5,GREEN);
        path(g,57,92,33,WHITE);
        for(int i=0;i<5;i++){
            int x=Math.max(0,i-2),z=Math.min(2,i);
            tile(g,32,33,x,z,i,BLUE);
            int tx=option==1?2-z:option==2?2-x:x;
            tile(g,118,33,tx,option==1?x:z,i,GREEN);
        }
        centered(g,"anchor",75,58,WHITE);
    }

    private void tile(GuiGraphics g,int cx,int cy,int x,int z,int index,int color){
        int px=cx+(x-1)*13,py=cy+(z-1)*13;
        frame(g,px-6,py-6,13,13,color);
        if(index==0||index==4)g.drawCenteredString(font,index==0?"1":"2",px,py-4,index==0?GOLD:WHITE);
        else g.fill(px-3,py-3,px+4,py+4,LINE);
    }

    private void legend(GuiGraphics g){
        for(int i=0;i<4;i++){
            int x=5+i%2*71,y=8+i/2*23;
            frame(g,x,y,18,18,STATUS[i]);
            g.renderItem(icon.apply("phase_logistical_transporter"),x+1,y+1);
            g.drawString(font,text(LEGEND[i]),x+21,y+5,STATUS[i],false);
        }
        centered(g,"last",75,56,WHITE);
    }

    private void route(GuiGraphics g,String topic,boolean second,int phase){
        boolean ports=topic.equals("ports"), filter=topic.equals("filter");
        int tint=ports?(second?BLUE:GOLD):filter?(second?GOLD:WHITE):GREEN;
        int input=ports && second?GREY:tint;
        g.renderItem(chest,4,21);
        path(g,20,34,29,input);
        frame(g,36,20,18,18,ports&&!second?GOLD:LINE);
        g.renderItem(icon.apply("phase_logistical_transporter"),37,21);
        g.fill(54,28,74,31,input);
        for(int i=0;i<2;i++){
            int y=i==0?13:45;
            boolean active=ports?second:second==(i==1);
            int color=active?tint:LINE;
            g.fill(72,Math.min(29,y),75,Math.max(29,y)+1,color);
            g.fill(74,y-1,88,y+2,color);
            frame(g,88,y-9,18,18,ports&&active?BLUE:LINE);
            g.renderItem(icon.apply("phase_logistical_transporter"),89,y-8);
            path(g,106,117,y,color);
            g.renderItem(barrel,118,y-8);
            centered(g,i==0?"a":"b",141,y-4,active?tint:GREY);
        }
        if(ports){
            if(second){
                spark(g,108+phase%9,13,BLUE);
                spark(g,108+phase%9,45,BLUE);
            }else spark(g,22+phase%10,29,GOLD);
        }else{
            int distance=phase*75/96;
            int px=distance<19?54+distance:distance<35?73:Math.min(115,73+distance-35);
            int py=29+(second?1:-1)*Math.clamp(distance-19,0,16);
            spark(g,px,py,tint==WHITE?BLUE:WHITE);
            g.renderItem(filter?(second?gold:iron):stone,4,3);
        }
        String caption=ports?(second?"outlet":"inlet"):filter?(second?"goldTo":"ironTo"):(second?"batchB":"batchA");
        centered(g,caption,75,58,tint);
    }

    void wireless(GuiGraphics g,int page,long time){
        g.pose().pushPose();
        g.pose().translate(169,21,0);
        frame(g,0,0,151,39,LINE);
        boolean cross=page==5;
        var pipe=icon.apply((cross?"singularity":"phase")+"_logistical_transporter");
        centered(g,cross?"overworld":"sender",30,4,GOLD);
        centered(g,cross?"nether":"receiver",120,4,BLUE);
        g.renderItem(chest,4,17);
        arrow(g,28,25,GOLD);
        g.renderItem(pipe,29,17);
        g.renderItem(pipe,106,17);
        arrow(g,128,25,BLUE);
        g.renderItem(barrel,130,17);
        for(int x=46;x<105;x+=6)g.fill(x,25,x+3,26,BLUE);
        spark(g,47+(int)(time/30%56),25,GREEN);
        g.renderItem(icon.apply("wireless_linker"),67,6);
        g.pose().popPose();
    }
}
