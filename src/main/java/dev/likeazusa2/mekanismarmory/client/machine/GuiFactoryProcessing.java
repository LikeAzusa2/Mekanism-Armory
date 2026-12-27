package dev.likeazusa2.mekanismarmory.client.machine;

import static dev.likeazusa2.mekanismarmory.client.machine.ChannelPicker.text;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import java.util.List;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

final class GuiFactoryProcessing extends GuiWindow {
    private final GuiAlloyFactory screen;
    private final boolean grouped;
    private final int lanes;

    GuiFactoryProcessing(GuiAlloyFactory screen,FactoryControl control) {
        super(screen,(screen.getXSize()-236)/2,16,236,control.grouping!=null?168:105,WindowType.UNSPECIFIED);
        this.screen=screen;
        grouped=control.grouping!=null;
        lanes=screen.getMenu().lanes();
        boolean instant=control.extension!=null && control.extension.instant();
        addChild(new GuiInnerScreen(screen,relativeX+7,relativeY+21,222,32,()->{
            int n=screen.getMenu().displayLimit;
            return List.of(text(instant?"per_tick":"per_batch",lanes*n),text("capacity",lanes,n,screen.settings.getInt("stacks")));
        }).padding(4));
        if(grouped) {
            for(int i=0;i<2;i++) {
                boolean enabled=i==0;
                var button=option(7+i*112,57,110,text(enabled?"pool":"separate"),()->screen.settings.getBoolean("sorting")==enabled,()->{
                    var tag=new CompoundTag();
                    tag.putBoolean("grouped",enabled);
                    screen.command("group",tag);
                });
                button.setTooltip(Tooltip.create(text(enabled?"pool_help":"separate_help")));
            }
        }
        int count=Integer.numberOfTrailingZeros(control.max)+1,w=224/count;
        for(int i=0;i<count;i++) {
            int n=1<<i;
            option(7+i*w,height-26,w-2,Component.literal("×"+n),()->screen.settings.getInt("multiplier")==n,()->{
                var tag=new CompoundTag();
                tag.putInt("multiplier",n);
                screen.command("batch",tag);
            });
        }
    }

    private MekanismButton option(int x,int y,int w,Component title,java.util.function.BooleanSupplier chosen,Runnable click) {
        return addChild(new MekanismButton(screen,relativeX+x,relativeY+y,w,18,title,
              (e,mx,my)->{if(!chosen.getAsBoolean())click.run();return true;},null) {
            private boolean selected;
            @Override public void renderForeground(GuiGraphics g,int mx,int my) {
                boolean on=chosen.getAsBoolean();
                if(selected!=on) {
                    selected=on;
                    setMessage(on?Component.literal("✓ ").append(title).withColor(0x75F5B5):title);
                }
                active=screen.settings.getBoolean("edit");
                super.renderForeground(g,mx,my);
            }
        });
    }

    @Override public void renderForeground(GuiGraphics g,int mx,int my) {
        super.renderForeground(g,mx,my);
        drawTitleText(g,text("processing"),6);
        var font=net.minecraft.client.Minecraft.getInstance().font;
        var caption=text("base");
        g.drawString(font,caption,relativeX+118-font.width(caption)/2,relativeY+height-40,0xFF404040,false);
        if(!grouped)return;
        boolean pooled=screen.settings.getBoolean("sorting");
        int columns=lanes/2;
        for(int i=0;i<lanes;i++) {
            int n=pooled?screen.getMenu().workers(i):1;
            int x=relativeX+118-9*columns+i%columns*18,y=relativeY+80+i/columns*18;
            g.fill(x,y,x+17,y+17,0xFF444444);
            g.fill(x+1,y+1,x+17,y+17,n>0?0xFF203334:0xFF747474);
            if(n>0)g.drawCenteredString(font,"×"+n,x+9,y+5,0xFF75F5B5);
        }
        var legend=text(pooled?"standby":"independent");
        g.drawString(font,legend,relativeX+118-font.width(legend)/2,relativeY+117,0xFF404040,false);
    }
}
