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

/** Two independently paged lists. No client-side world lookup for remote rows. */
final class ChannelBrowser {
    private static final int GREEN=0xFF75F5B5, GRAY=0xFFACB7BB, WHITE=0xFFE7EFF2;
    private CompoundTag data, selected;
    EditBox search, editor;
    private String label;
    private String prefix="", name="", kind="", currentName="", currentKind="";
    private int page, overviewPage, request, wait;
    private Boolean pin;
    private int fault;

    static Component text(String key,Object... args) {
        return Component.translatable("gui.mekanismarmory.pipe."+key,args);
    }

    void open(CompoundTag applied,String type) {
        currentName=applied.getBoolean("wireless") ? applied.getString("frequency") : "";
        currentKind=type;
        prefix="";
        search=null;
        overviewPage=0;
        data=null;
        select(type,currentName);
    }

    private void select(String type,String frequency) {
        kind=type;
        name=frequency;
        editor=null;
        label=null;
        selected=null;
        page=0;
        request++;
        wait=0;
        pin=null;
        fault=0;
    }

    void scroll(boolean left,int step) {
        var source=left?data:selected;
        int next=(left?overviewPage:page)+step;
        if (editor!=null || source==null || next<0 || next>=source.getInt("pages")) return;
        if (left) {
            overviewPage=next;
            select("","");
        } else {
            page=next;
            fault=0;
            request++;
            wait=0;
        }
    }

    void tick(BlockPos pos,long token) {
        if (editor==null && wait--<=0) {
            PipelinePackets.directory(pos,token,kind,name,page,request,prefix,overviewPage,pin,label);
            wait=pin!=null || label!=null || data==null || selected==null && !name.isEmpty()?4:19;
        }
    }

    boolean receive(CompoundTag next) {
        if (next.getInt("request")!=request) return false;
        pin=null;
        label=null;
        wait=19;
        if (next.equals(data)) return false;
        data=next;
        overviewPage=data.getInt("page");
        selected=data.getCompound("selected");
        name=selected.getString("name");
        kind=selected.getString("kind");
        page=selected.getInt("page");
        return true;
    }

    void background(GuiGraphics g,Font font,int left,int top) {
        for (int x=8;x<=114;x+=106) {
            int w=x==8?103:124;
            GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,left+x,top+52,w,142,256,256);
            var source=x==8?data:selected;
            if (source==null || source.getInt("count")==0)
                g.drawCenteredString(font,fit(font,text(source==null?"query":x==8?
                      (prefix.isEmpty()?"no_channels":"no_match"):"no_members").getString(),w-10),left+x+w/2,top+119,GRAY);
        }
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,left+114,top+30,103,19,256,256);
        g.drawString(font,fit(font,name.isEmpty()?text("directory").getString():name,93),left+119,top+35,GREEN,false);
    }

    private static String fit(Font font,String value,int width) {
        return font.width(value)<=width ? value : font.plainSubstrByWidth(value,width-font.width("…"))+"…";
    }

    void finishLabel(boolean save,Runnable rebuild) {
        if (save) {
            label=editor.getValue();
            request++;
            wait=0;
        }
        editor=null;
        rebuild.run();
    }

    void widgets(int x,int y,Consumer<GuiPipelineButton> add,Runnable back,Runnable rebuild,Consumer<String> bind) {
        if (!currentName.isEmpty())
            add.accept(new GuiPipelineButton(x+156,y+6,61,16,text("current_channel"),() -> {
                select(currentKind,currentName);
                rebuild.run();
            }));
        if (search==null) {
            search=new EditBox(Minecraft.getInstance().font,x+8,y+31,103,17,text("find_channel"));
            search.setMaxLength(24);
            search.setHint(text("find_channel"));
            search.setResponder(value -> {
                prefix=value.strip();
                overviewPage=0;
                select("","");
                wait=3;
            });
        }
        search.setPosition(x+8,y+31);
        boolean pinned=false, visible=false;
        String display="";
        if (data!=null) {
            var rows=data.getList("rows",Tag.TAG_COMPOUND);
            for(int i=0;i<rows.size();i++) {
                var entry=rows.getCompound(i);
                if (entry.getString("name").equals(name) && entry.getString("kind").equals(kind)) {
                    display=entry.getString("label");
                    pinned=entry.getBoolean("pinned");
                    visible=true;
                }
                add.accept(row(x+11,y+55+27*i,entry,true,rebuild));
            }
        }
        var faults=new java.util.ArrayList<CompoundTag>();
        if (selected!=null) {
            var rows=selected.getList("rows",Tag.TAG_COMPOUND);
            for(int i=0;i<rows.size();i++) {
                var member=rows.getCompound(i);
                if (!member.getBoolean("online") || member.contains("reason")) faults.add(member);
                add.accept(row(x+117,y+55+27*i,member,false,rebuild));
            }
        }
        var warning=new GuiPipelineButton(x+90,y+6,20,16,Component.literal("!"),()->{
            var entry=faults.get(fault%faults.size());
            fault=(fault+1)%faults.size();
            String dim=entry.getString("dim");
            var pos=BlockPos.of(entry.getLong("pos"));
            if (!PipeMarker.matches(dim,pos,kind,name)) PipeMarker.toggle(dim,pos,kind,name);
            rebuild.run();
        });
        warning.active=!faults.isEmpty() && editor==null;
        warning.setTooltip(Tooltip.create(RadioDrawing.text("fault")));
        add.accept(warning.accent(warning.active?RadioDrawing.IN:0));
        boolean editing=editor!=null;
        String initial=display;
        var rename=new GuiPipelineButton(x+134,y+6,20,16,Component.literal(editing?"✓":"Aa"),()->{
            if (editor!=null) finishLabel(true,rebuild);
            else {
                editor=new EditBox(Minecraft.getInstance().font,x+114,y+31,103,17,RadioDrawing.text("label"));
                editor.setMaxLength(24);
                editor.setValue(initial);
                editor.setHint(Component.literal(name));
                request++;
                rebuild.run();
            }
        });
        rename.active=visible;
        rename.setTooltip(Tooltip.create(RadioDrawing.text(editing?"save_label":"label")));
        add.accept(rename);
        boolean disconnect=currentName.equals(name) && currentKind.equals(kind);
        var join=new GuiPipelineButton(x+112,y+6,20,16,Component.literal(disconnect?"−":"+"),()->bind.accept(disconnect?"":name));
        join.active=!editing && !name.isEmpty() && currentKind.equals(kind);
        join.setTooltip(Tooltip.create(ChannelPicker.text(disconnect?"disconnect":"use")));
        add.accept(join);
        boolean target=!pinned;
        var star=new GuiPipelineButton(x+219,y+30,19,19,Component.literal(pinned?"★":"☆"),()->{
            pin=target;
            overviewPage=0;
            request++;
            wait=0;
        }).accent(pinned?0xFFFFCE56:0);
        star.active=visible && !editing;
        star.setTooltip(Tooltip.create(RadioDrawing.text(pinned?"unpin":"pin")));
        add.accept(star);
        add.accept(new GuiPipelineButton(x+8,y+198,41,18,text("back"),back));
        var lines=new GuiPipelineButton(x+114,y+198,43,18,text(PipeMarker.links?"links_on":"links_off"),()->{
            PipeMarker.toggleLinks();
            rebuild.run();
        });
        lines.setTooltip(Tooltip.create(text("links_tip")));
        add.accept(lines);
        var clear=new GuiPipelineButton(x+159,y+198,19,18,Component.literal("×"),()->{
            PipeMarker.clear();
            rebuild.run();
        });
        clear.active=PipeMarker.active();
        clear.setTooltip(Tooltip.create(text("clear_marker")));
        add.accept(clear);
        for (boolean left:new boolean[]{true,false}) {
            var source=left?data:selected;
            int index=left?overviewPage:page, total=source==null?1:Math.max(1,source.getInt("pages"));
            for(int step:new int[]{-1,1}) {
                boolean prev=step<0;
                var button=new GuiPipelineButton(x+(left?51:180)+(prev?0:30),y+198,28,18,
                      Component.literal(prev?"◀":"▶"),()->scroll(left,step));
                button.active=index+step>=0 && index+step<total;
                button.setTooltip(Tooltip.create(text(prev?"prev":"next").copy().append("  "+(index+1)+"/"+total)));
                add.accept(button);
            }
        }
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
        String compactType=overview?RadioDrawing.text(type).getString():subtitle;
        String info=overview?text("members",row.getInt("size")).getString():text(status).getString();
        String rate=overview?"":speed(type,row.getDouble("rate"));
        ItemStack icon=overview?Kind.valueOf(type.toUpperCase(Locale.ROOT)).block(PipelineTier.SINGULARITY)
              .asItem().getDefaultInstance():ItemStack.EMPTY;
        var tip=Component.literal(title+"  ·  "+info+"\n"+subtitle);
        if (!overview) tip.append("  ·  "+rate+"\n").append(text("marker_tip"));
        if (!row.getString("reason").isEmpty()) tip.append(" · ").append(ChannelPicker.text(row.getString("reason")));
        boolean chosen=overview && type.equals(kind) && title.equals(name);
        boolean pinned=row.getBoolean("pinned");
        String display=row.contains("label")?row.getString("label"):title;
        var button=new GuiPipelineButton(x,y,overview?97:118,26,tip,()->{
            if (data==null || editor!=null || !overview && selected==null) return;
            if (overview) select(type,title);
            else PipeMarker.toggle(dim,location,type,name);
            rebuild.run();
        }) {
            @Override public void renderWidget(GuiGraphics g,int mx,int my,float partial) {
                var font=Minecraft.getInstance().font;
                boolean marked=!overview && PipeMarker.matches(dim,location,type,name);
                int color=marked?0xFF65EAFF:row.contains("reason")?0xFFFFBD68:overview||online?GREEN:row.getBoolean("disabled")?0xFFFFBD68:GRAY;
                int l=getX(),t=getY();
                RadioDrawing.row(g,l,t,width,27,chosen||marked,isHoveredOrFocused());
                if (overview) {
                    g.renderItem(icon,l+4,t+5);
                    g.drawString(font,fit(font,display,pinned?60:72),l+22,t+3,chosen?GREEN:WHITE,false);
                    g.drawString(font,fit(font,compactType,72),l+22,t+15,GRAY,false);
                    if (pinned) g.drawString(font,"★",l+85,t+3,0xFFFFCE56,false);
                } else {
                    g.fill(l+4,t+4,l+7,t+22,color);
                    String value=fit(font,rate,69);
                    g.drawString(font,fit(font,title,Math.max(29,103-font.width(value))),l+10,t+3,WHITE,false);
                    g.drawString(font,value,l+114-font.width(value),t+3,color,false);
                    g.drawString(font,fit(font,subtitle,103),l+10,t+15,marked?GREEN:GRAY,false);
                }
            }
        };
        button.setTooltip(Tooltip.create(tip));
        button.setTooltipDelay(java.time.Duration.ofMillis(650));
        return button;
    }
}
