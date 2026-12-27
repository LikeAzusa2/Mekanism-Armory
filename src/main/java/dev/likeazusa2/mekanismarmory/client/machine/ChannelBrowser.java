package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import java.util.Locale;
import java.util.function.Consumer;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiInnerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** A read-only page of the configurator. No client-side world lookup for remote rows. */
final class ChannelBrowser {
    private static final int GREEN=0xFF75F5B5, GRAY=0xFFACB7BB, WHITE=0xFFE7EFF2;
    private CompoundTag data;
    EditBox search;
    private String prefix="";
    private String name="",kind="",currentName="",currentKind="";
    private int page,pages=1,request,wait,overviewPage;
    private Component header=Component.empty();

    static Component text(String key,Object... args) {
        return Component.translatable("gui.mekanismarmory.pipe."+key,args);
    }

    boolean details() {return !name.isEmpty();}

    void open(CompoundTag applied,String type) {
        currentName=applied.getBoolean("wireless") ? applied.getString("frequency") : "";
        currentKind=type;
        prefix="";
        select("","",0);
    }

    private void select(String type,String frequency,int index) {
        if (name.isEmpty()) overviewPage=page;
        name=frequency;
        kind=type;
        page=index;
        request++;
        data=null;
        wait=0;
    }

    void scroll(int step) {
        if (data!=null && page+step>=0 && page+step<pages) select(kind,name,page+step);
    }

    void tick(BlockPos pos,long token) {
        if (wait--<=0) {
            PipelinePackets.directory(pos,token,kind,name,page,request,prefix);
            wait=data==null ? 4 : 19;
        }
    }

    boolean receive(CompoundTag next) {
        if (next.getInt("request")!=request || !name.equals(next.getString("name"))
              || !kind.equals(next.getString("kind")) || next.equals(data)) return false;
        data=next;
        wait=19;
        page=data.getInt("page");
        pages=data.getInt("pages");
        header=name.isEmpty() ? text("private_count",data.getInt("count"))
              : text("channel_count",name,data.getInt("count"));
        return true;
    }

    void background(GuiGraphics g,Font font,int left,int top) {
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,left+8,top+31,230,18,256,256);
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,left+8,top+52,230,142,256,256);
        g.drawString(font,fit(font,(data==null?text("query"):header).getString(),name.isEmpty()?107:150),left+13,top+36,GREEN,false);
        if (data==null || data.getInt("count")==0) g.drawCenteredString(font,
              text(data==null?"query":name.isEmpty()?(prefix.isEmpty()?"no_channels":"no_match"):"no_members"),left+123,top+117,GRAY);
        if (!name.isEmpty()) {
            String type=fit(font,text(kind).getString(),132);
            g.drawString(font,type,left+214-font.width(type),top+10,0xFF424242,false);
        }
        g.drawCenteredString(font,(page+1)+" / "+pages,left+116,top+203,0xFFFFFFFF);
    }

    private static String fit(Font font,String value,int width) {
        return font.width(value)<=width ? value : font.plainSubstrByWidth(value,width-font.width("…"))+"…";
    }

    void widgets(int x,int y,Consumer<GuiPipelineButton> add,Runnable back,Runnable rebuild) {
        boolean overview=name.isEmpty();
        if (overview && !currentName.isEmpty())
            add.accept(new GuiPipelineButton(x+156,y+6,61,16,text("current_channel"),() -> {
                select(currentKind,currentName,0);
                rebuild.run();
            }));
        if (!overview) {
            var lines=new GuiPipelineButton(x+169,y+31,69,18,text(PipeMarker.links?"links_on":"links_off"),()->{
                PipeMarker.toggleLinks();
                rebuild.run();
            });
            lines.setTooltip(Tooltip.create(text("links_tip")));
            add.accept(lines);
        }
        search=null;
        if (overview) {
            search=new EditBox(Minecraft.getInstance().font,x+124,y+32,113,16,text("find_channel"));
            search.setMaxLength(24);
            search.setHint(text("find_channel"));
            search.setValue(prefix);
            search.setResponder(value -> {
                prefix=value;
                page=0;
                request++;
                wait=2;
            });
        }
        if (data!=null) {
            var rows=data.getList("rows",Tag.TAG_COMPOUND);
            for(int i=0;i<rows.size();i++)add.accept(row(x+11,y+55+27*i,rows.getCompound(i),overview,rebuild));
        }
        add.accept(new GuiPipelineButton(x+8,y+198,51,18,text("back"),() -> {
            if (overview) back.run();
            else {select("","",overviewPage);rebuild.run();}
        }));
        var prev=new GuiPipelineButton(x+65,y+198,18,18,text("prev"),()->scroll(-1)).icon("button/left",12);
        prev.active=page>0;
        add.accept(prev);
        var next=new GuiPipelineButton(x+149,y+198,18,18,text("next"),()->scroll(1)).icon("button/right",12);
        next.active=page+1<pages;
        add.accept(next);
        var clear=new GuiPipelineButton(x+172,y+198,66,18,text("clear_marker"),() -> {
            PipeMarker.clear();
            rebuild.run();
        });
        clear.active=PipeMarker.active();
        add.accept(clear);
    }

    static String dimension(String id) {
        return switch(id) {
            case "minecraft:overworld" -> text("overworld").getString();
            case "minecraft:the_nether" -> text("nether").getString();
            case "minecraft:the_end" -> text("end").getString();
            default -> id;
        };
    }

    static String speed(String type,double value) {
        String unit=switch(type) {
            case "logistical_transporter" -> text("per_second").getString();
            case "universal_cable" -> "J/s";
            case "thermodynamic_conductor" -> text("heat_per_second").getString();
            default -> "mB/s";
        };
        String number=value>0 && value<0.01 ? "<0.01" : value==Math.rint(value)
              ? Long.toString((long)value) : String.format(Locale.ROOT,"%.2f",value);
        return number+" "+unit;
    }

    private GuiPipelineButton row(int x,int y,CompoundTag row,boolean overview,Runnable rebuild) {
        String type=overview?row.getString("kind"):kind;
        String dim=row.getString("dim");
        BlockPos location=BlockPos.of(row.getLong("pos"));
        boolean online=row.getBoolean("online");
        String status=online?"online":row.getBoolean("disabled")?"radio_disabled":"offline";
        String title=overview?row.getString("name"):dimension(dim)+(row.getBoolean("factory")?" · "+text("factory").getString():"");
        String subtitle=overview?text(type).getString():location.toShortString();
        String info=overview?text("members",row.getInt("size")).getString():text(status).getString();
        String rate=overview?"":speed(type,row.getDouble("rate"));
        ItemStack icon=overview?Kind.valueOf(type.toUpperCase(Locale.ROOT)).block(PipelineTier.SINGULARITY)
              .asItem().getDefaultInstance():ItemStack.EMPTY;
        var tip=Component.literal(title+"  ·  "+info+"\n"+subtitle);
        if (!overview) tip.append("  ·  "+rate+"\n").append(text("marker_tip"));
        var button=new GuiPipelineButton(x,y,224,26,tip,()->{
            if (data==null) return;
            if (overview) select(type,title,0);
            else PipeMarker.toggle(dim,location,type,name);
            rebuild.run();
        }) {
            @Override public void renderWidget(GuiGraphics g,int mx,int my,float partial) {
                var font=Minecraft.getInstance().font;
                boolean marked=!overview && PipeMarker.matches(dim,location,type,name);
                int color=marked?0xFF65EAFF:overview||online?GREEN:row.getBoolean("disabled")?0xFFFFBD68:GRAY;
                int l=getX(),t=getY(),right=l+219;
                if (marked || isHoveredOrFocused()) g.fill(l,t,l+224,t+26,marked?0x704492A2:0x50458370);
                g.fill(l,t+26,l+224,t+27,0xFF354042);
                if (overview) g.renderItem(icon,l+3,t+5);
                else {
                    g.fill(l+4,t+5,l+7,t+21,color);
                    if (marked) g.drawString(font,"+",l+10,t+9,color,false);
                }
                int start=l+(overview?23:20);
                String value=fit(font,rate,91);
                g.drawString(font,fit(font,title,right-start-font.width(info)-6),start,t+3,WHITE,false);
                g.drawString(font,fit(font,subtitle,right-start-font.width(value)-4),start,t+15,GRAY,false);
                g.drawString(font,info,right-font.width(info),t+3,color,false);
                g.drawString(font,value,right-font.width(value),t+15,color,false);
            }
        };
        button.setTooltip(Tooltip.create(tip));
        button.setTooltipDelay(java.time.Duration.ofMillis(650));
        return button;
    }
}
