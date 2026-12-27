package dev.likeazusa2.mekanismarmory.client.machine;

import static dev.likeazusa2.mekanismarmory.client.machine.ChannelPicker.text;
import static dev.likeazusa2.mekanismarmory.client.machine.GuiAlloyFactory.controlText;

import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio.Port;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.text.GuiTextField;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/** One port per write. Only the visible channel page is polled. */
final class GuiFactoryWireless extends GuiWindow {
    enum View { HOME, PICK, CONFIRM, MEMBERS }
    private final GuiAlloyFactory screen;
    private final FactoryControl control;
    private final View view;
    private final ChannelPicker picker=new ChannelPicker();
    private final Port port;
    private final String current;
    private final MekanismButton[] rows=new MekanismButton[5];
    private MekanismButton action,prev,next,createDefault;
    private GuiTextField query;
    private boolean waiting;
    private long markerToken;
    private Component notice;

    static GuiFactoryWireless home(GuiAlloyFactory screen,FactoryControl ctrl,Port selected) {
        if(selected==null) {
            var spec=ctrl.extension;
            selected=spec!=null && spec.process().equals("washing")?Port.GAS_OUTPUT:
                  spec!=null && spec.process().equals("crystallizing")?Port.CHEMICAL:
                  ctrl.radio.supports(Port.INPUT)?Port.INPUT:ctrl.radio.supports(Port.OUTPUT)?Port.OUTPUT:Port.POWER;
        }
        return new GuiFactoryWireless(screen,ctrl,View.HOME,selected,"");
    }

    private static int height(FactoryControl c,View view) {
        return switch(view) {
            case HOME -> 98+20*(int)Arrays.stream(Port.values()).filter(c.radio::supports).count();
            case PICK -> 204;
            case MEMBERS -> 197;
            case CONFIRM -> 107;
        };
    }

    private GuiFactoryWireless(GuiAlloyFactory screen,FactoryControl ctrl,View view,Port port,String value) {
        super(screen,(screen.getXSize()-244)/2,12,244,height(ctrl,view),WindowType.UNSPECIFIED);
        this.screen=screen;
        this.view=view;
        this.port=port;
        control=ctrl;
        current=screen.settings.getString(port.key);
        screen.wireless=this;
        switch(view) {
            case HOME -> overview();
            case PICK -> listing(false);
            case MEMBERS -> {
                picker.details=value;
                listing(true);
            }
            case CONFIRM -> {
                panel(21,32,()->List.of(label(port),Component.literal(current+" → ").append(value.isEmpty()?text("disconnect"):Component.literal(value))));
                panel(56,19,()->List.of(notice==null?text("one_port"):notice));
                button(7,80,110,text("cancel"),this::back);
                action=button(121,80,116,text("confirm"),()->submit(value));
            }
        }
    }

    private void show(View next,Port p,String value) {
        close();
        screen.addWindow(new GuiFactoryWireless(screen,control,next,p,value));
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && view!=View.HOME && !waiting) {
            back();
            return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public void close() {
        if(screen.wireless==this)screen.wireless=null;
        super.close();
    }

    private void back() {show(View.HOME,port,"");}

    private MekanismButton button(int x,int y,int width,Component title,Runnable click) {
        return addChild(new MekanismButton(screen,relativeX+x,relativeY+y,width,18,title,
              (e,mx,my)->{if(!waiting)click.run();return true;},null));
    }

    private void panel(int y,int h,Supplier<List<Component>> lines) {
        addChild(new GuiInnerScreen(screen,relativeX+7,relativeY+y,230,h,lines).padding(4));
    }

    private Component label(Port p) {
        if(control.extension!=null) {
            if(control.extension.process().equals("washing")) {
                if(p==Port.GAS_OUTPUT)return text("send_slurry");
                if(p==Port.FLUID)return text("water");
            }
            if(control.extension.process().equals("crystallizing") && p==Port.CHEMICAL)return text("get_slurry");
        }
        return controlText(p.key);
    }

    private Component defaultChannel() {
        if(control.extension!=null && (control.extension.process().equals("washing") && port==Port.GAS_OUTPUT ||
              control.extension.process().equals("crystallizing") && port==Port.CHEMICAL))return text("wash_line");
        return text(switch(port) {
            case POWER -> "power_line";
            case CHEMICAL,GAS_OUTPUT -> "chem_line";
            case FLUID,FLUID_OUTPUT -> "fluid_line";
            case OUTPUT,SECONDARY -> "goods_line";
            default -> "supply_line";
        });
    }

    private void overview() {
        panel(20,30,()->{
            var live=picker.data.getCompound("live");
            var route=label(port).copy().append(port.sends()?" → ":" ← ").append(current.isEmpty()?text("none"):Component.literal(current));
            Component state=notice!=null?notice:current.isEmpty()?text("pick_tip"):picker.data.isEmpty()?
                  ChannelBrowser.text("query"):ChannelPicker.live(live,port.kind().id);
            return List.of(route,state);
        });
        int y=53;
        for(Port p:Port.values()) {
            if(!control.radio.supports(p))continue;
            String name=screen.settings.getString(p.key);
            var select=button(7,y,84,label(p).copy().withColor(p==port?0x75F5B5:0xFFFFFF),()->show(View.HOME,p,""));
            select.setTooltip(Tooltip.create(text("focus_port")));
            addChild(new GuiInnerScreen(screen,relativeX+93,relativeY+y,92,18,()->List.of(name.isEmpty()?text("none"):Component.literal(name))).padding(4));
            button(187,y,50,text(name.isEmpty()?"select":"change"),()->show(View.PICK,p,""));
            y+=20;
        }
        action=button(7,y,230,ChannelBrowser.text("query"),()->{
            var suggested=picker.suggestion();
            if(!current.isEmpty())show(View.MEMBERS,port,current);
            else if(suggested!=null)submit(suggested.getString("name"));
            else if(picker.data.getInt("count")==0)submit(defaultChannel().getString());
            else show(View.PICK,port,"");
        });
        action.active=false;
        button(7,y+20,113,text("channels"),()->show(View.PICK,port,""));
        button(124,y+20,113,text("advanced"),()->{
            close();
            screen.addWindow(new GuiFactoryPanel(screen,control,screen.settings));
        });
    }

    private void listing(boolean members) {
        if(members) {
            panel(20,18,()->List.of(Component.literal(picker.details)));
        } else {
            query=addChild(new GuiTextField(screen,this,relativeX+7,relativeY+20,159,18));
            query.setMaxLength(24);
            query.setTooltip(Tooltip.create(text("search")));
            query.setResponder(s->{picker.search(s);updateRows();});
            query.setEnterHandler(this::typed);
            action=button(168,20,69,text("create"),this::typed);
        }
        for(int i=0;i<rows.length;i++) {
            int index=i;
            rows[i]=button(7,41+i*20,230,Component.empty(),()->choose(index,members));
        }
        prev=button(7,142,42,Component.literal("◀"),()->turn(-1));
        prev.setTooltip(Tooltip.create(ChannelBrowser.text("prev")));
        next=button(195,142,42,Component.literal("▶"),()->turn(1));
        next.setTooltip(Tooltip.create(ChannelBrowser.text("next")));
        addChild(new GuiInnerScreen(screen,relativeX+51,relativeY+142,142,18,()->
              List.of(notice!=null?notice:picker.data.isEmpty()?ChannelBrowser.text("query"):
                    picker.rows().isEmpty()?text("no_match"):picker.pagination())).padding(4));
        button(7,166,66,ChannelBrowser.text("back"),this::back);
        if(members) {
            button(76,166,80,ChannelBrowser.text(PipeMarker.links?"links_on":"links_off"),()->{
                PipeMarker.toggleLinks();
                show(View.MEMBERS,port,picker.details);
            });
            button(159,166,78,ChannelBrowser.text("clear_marker"),PipeMarker::clear);
        } else {
            if(current.isEmpty())createDefault=button(76,166,161,text("suggest_new",defaultChannel()),
                  ()->chooseName(defaultChannel().getString()));
            else button(76,166,161,text("disconnect"),()->chooseName(""));
        }
        updateRows();
    }

    private void typed() {
        if(!waiting && !picker.prefix.isEmpty() && !picker.data.isEmpty())chooseName(picker.prefix);
    }

    private void turn(int step) {
        picker.turn(step);
        updateRows();
    }

    private void choose(int index,boolean members) {
        if(index>=picker.rows().size())return;
        var row=picker.row(index);
        if(members) {
            PipeMarker.toggle(row.getString("dim"),BlockPos.of(row.getLong("pos")),port.kind().id,picker.details);
            updateRows();
        } else chooseName(row.getString("name"));
    }

    private void chooseName(String name) {
        if(name.equals(current))back();
        else if(current.isEmpty())submit(name);
        else show(View.CONFIRM,port,name);
    }

    private void submit(String name) {
        if(waiting)return;
        var tag=new CompoundTag();
        tag.putString("port",port.key);
        tag.putString("expected",current);
        tag.putString("value",name);
        waiting=true;
        notice=ChannelBrowser.text("query");
        screen.command("port",tag);
    }

    void acknowledged(boolean accepted) {
        if(!waiting)return;
        back();
        if(!accepted)screen.wireless.notice=Component.translatable("pipe.mekanismarmory.stale");
    }

    void poll() {
        if(waiting || view==View.CONFIRM)return;
        picker.tick(q->{q.putString("port",port.key);screen.command("picker",q);});
    }

    void receive(CompoundTag data) {
        if(!picker.receive(data))return;
        if(view==View.MEMBERS && markerToken!=data.getLong("token")) {
            markerToken=data.getLong("token");
            PipeMarker.session(markerToken);
        }
        if(view==View.HOME) {
            action.active=true;
            var suggestion=picker.suggestion();
            if(!current.isEmpty())action.setMessage(text("details",current));
            else if(suggestion!=null)action.setMessage(text("join",suggestion.getString("name"),ChannelPicker.peer(suggestion)));
            else if(picker.data.getInt("count")==0)action.setMessage(text("suggest_new",defaultChannel()));
            else action.setMessage(text("pick_for",label(port)));
            action.setTooltip(Tooltip.create(action.getMessage()));
        } else updateRows();
    }

    private void updateRows() {
        if(prev==null)return;
        if(createDefault!=null) {
            boolean available=picker.prefix.isEmpty() && !picker.data.isEmpty() && picker.data.getInt("count")==0;
            createDefault.active=available;
            createDefault.setMessage(available?text("suggest_new",defaultChannel()):text("search"));
        }
        prev.active=picker.page>0;
        next.active=picker.page+1<picker.data.getInt("pages");
        if(action!=null) {
            action.active=!picker.prefix.isEmpty() && !picker.data.isEmpty();
            action.setMessage(text(picker.row(0).getString("name").equals(picker.prefix)&&!picker.prefix.isEmpty()?"use":"create"));
        }
        for(int i=0;i<5;i++) {
            var b=rows[i];
            b.visible=b.active=i<picker.rows().size();
            if(!b.visible)continue;
            var item=picker.row(i);
            if(view==View.MEMBERS) {
                String dim=item.getString("dim");
                BlockPos pos=BlockPos.of(item.getLong("pos"));
                var message=Component.literal((PipeMarker.matches(dim,pos,port.kind().id,picker.details)?"+ ":"")+
                      ChannelBrowser.dimension(dim)+"  "+pos.toShortString()+"  ").append(ChannelBrowser.text(item.getBoolean("online")?
                      "online":item.getBoolean("disabled")?"radio_disabled":"offline")).append("  "+ChannelBrowser.speed(port.kind().id,item.getDouble("rate")));
                b.setMessage(message);
                b.setTooltip(Tooltip.create(message.copy().append("\n").append(ChannelBrowser.text("marker_tip"))));
            } else {
                b.setMessage(ChannelPicker.title(item));
                b.setTooltip(Tooltip.create(ChannelPicker.title(item).copy().append("  ").append(ChannelPicker.peer(item))));
            }
        }
    }

    @Override public void renderForeground(GuiGraphics g,int mx,int my) {
        super.renderForeground(g,mx,my);
        drawTitleText(g,switch(view) {
            case HOME -> controlText("radio");
            case CONFIRM -> text("confirm");
            case PICK -> text("pick_for",label(port));
            case MEMBERS -> text("details",picker.details);
        },6);
    }
}
