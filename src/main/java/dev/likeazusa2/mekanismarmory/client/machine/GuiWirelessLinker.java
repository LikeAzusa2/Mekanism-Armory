package dev.likeazusa2.mekanismarmory.client.machine;

import static dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinker.text;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio.Port;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinker;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinker.Role;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiInnerScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

public final class GuiWirelessLinker extends Screen {
    private final CompoundTag data;
    private final ListTag rows;
    private final int page, pages;
    private final CompoundTag profiles = new CompoundTag();
    private int left, top;
    private EditBox name;
    private GuiPipelineButton send, receive, resource, mode, socket, create, remove, save;
    private Kind kind;
    private Role role;
    private Port port;
    private boolean waiting;

    public GuiWirelessLinker(CompoundTag data) {
        super(Component.translatable("item.mekanismarmory.wireless_linker"));
        this.data = data;
        var directory = data.getCompound("directory");
        rows = directory.getList("rows", Tag.TAG_COMPOUND);
        page = directory.getInt("page");
        pages = directory.getInt("pages");
        kind = WirelessLinker.kind(data);
        role = WirelessLinker.role(data);
        port = WirelessLinker.port(data);
        for (String key : java.util.List.of("tx","rx","quick")) profiles.put(key,data.getCompound(key).copy());
    }

    @Override
    protected void init() {
        left = (width - 270) / 2;
        top = (height - 198) / 2;
        String value = name == null ? data.getString("name") : name.getValue();
        name = addRenderableWidget(new EditBox(font,left+121,top+86,95,17,text("name")));
        name.setMaxLength(24);
        name.setFilter(input->input.chars().noneMatch(c->Character.isISOControl(c)||c==167));
        name.setValue(value);
        send = button(121,21,141,()->select(Role.SEND));
        receive = button(121,40,141,()->select(Role.RECEIVE));
        mode = button(121,59,141,()->select(switch(role) {
            case AUTO, FOLLOW -> Role.CHANNEL;
            case CHANNEL -> Role.MANAGE;
            default -> Role.AUTO;
        }));
        create = button(218,86,21,()->submit(page,"create"));
        create.setMessage(Component.literal("+"));
        create.setTooltip(net.minecraft.client.gui.components.Tooltip.create(text("create")));
        remove = button(241,86,21,()->submit(page,"remove"));
        remove.setMessage(Component.literal("−"));
        remove.setTooltip(net.minecraft.client.gui.components.Tooltip.create(text("delete")));
        resource = button(121,116,141,()->{
            kind = kind == null ? Kind.values()[0] : kind.ordinal()+1 == Kind.values().length ? null : Kind.values()[kind.ordinal()+1];
            port = null;
            update();
        });
        socket = button(121,146,141,()->{
            int i = port == null ? 0 : port.ordinal()+1;
            while (i < Port.values().length) {
                var choice = Port.values()[i];
                if ((kind==null || choice.kind()==kind) && choice.sends()==(role==Role.SEND)) break;
                i++;
            }
            port = i==Port.values().length ? null : Port.values()[i];
            update();
        });
        var previous=button(9,172,20,()->submit(page-1,""));
        previous.setMessage(Component.literal("<"));
        previous.active=page>0;
        var next=button(90,172,20,()->submit(page+1,""));
        next.setMessage(Component.literal(">"));
        next.active=page+1<pages;
        var reset=button(121,172,66,()->{
            if(role==Role.FOLLOW)role=Role.AUTO;
            kind=null;
            port=null;
            name.setValue("");
            update();
        });
        reset.setMessage(text("clear"));
        save=button(190,172,72,()->submit(-1,""));
        save.setMessage(text("save"));
        save.accent(RadioDrawing.ON);
        name.setResponder(ignored->{
            if(role==Role.FOLLOW)role=Role.AUTO;
            update();
        });
        update();
    }

    private GuiPipelineButton button(int x,int y,int w,Runnable action) {
        return addRenderableWidget(new GuiPipelineButton(left+x,top+y,w,17,Component.empty(),action));
    }

    private void remember() {
        var entry=new CompoundTag();
        entry.putString("name",name.getValue().strip());
        if(kind!=null)entry.putString("kind",kind.id);
        if(port!=null)entry.putString("port",port.key);
        profiles.put(WirelessLinker.slot(role),entry);
    }

    private void select(Role next) {
        if (role==next) return;
        remember();
        role=next;
        var entry=profiles.getCompound(WirelessLinker.slot(role));
        kind=WirelessLinker.kind(entry);
        port=WirelessLinker.port(entry);
        name.setValue(entry.getString("name"));
        update();
    }

    private Component slotTitle(Role option) {
        String value=profiles.getCompound(WirelessLinker.slot(option)).getString("name");
        return text(option==Role.SEND?"tx":"rx").copy().append("  ").append(value.isEmpty()?"—":value);
    }

    private void update() {
        remember();
        boolean explicit=role==Role.SEND || role==Role.RECEIVE;
        boolean blank=name.getValue().isBlank();
        send.setMessage(slotTitle(Role.SEND));
        receive.setMessage(slotTitle(Role.RECEIVE));
        send.accent(role==Role.SEND?RadioDrawing.IN:0);
        receive.accent(role==Role.RECEIVE?RadioDrawing.OUT:0);
        mode.setMessage(text(explicit?"quick":role.name()));
        mode.accent(explicit?0:RadioDrawing.ON);
        name.setHint(text(explicit?"select": "generate"));
        resource.setMessage(kind == null ? text("any") : RadioDrawing.text(kind.id));
        socket.active=explicit && kind!=Kind.THERMODYNAMIC_CONDUCTOR;
        socket.setMessage(port == null ? text("any") : Component.translatable("gui.mekanismarmory.factory." + port.key));
        create.active=!blank && kind!=null;
        create.accent(create.active?RadioDrawing.ON:0);
        remove.active=false;
        for(int i=0;i<rows.size();i++){
            var row=rows.getCompound(i);
            if (matches(row)) {
                create.active=false;
                create.accent(0);
                remove.active=row.getInt("size")==0;
            }
        }
        save.active=!explicit || !blank;
    }

    private boolean matches(CompoundTag row) {
        return kind==WirelessLinker.kind(row) && row.getString("name").equals(name.getValue().strip());
    }

    private void submit(int requested,String action) {
        if (waiting || requested < 0 && !save.active || requested >= pages || requested < -1) return;
        waiting=true;
        remember();
        var tag=profiles.copy();
        tag.merge(profiles.getCompound(WirelessLinker.slot(role)));
        tag.putLong("token",data.getLong("token"));
        tag.putString("role",role.name());
        if (requested>=0) tag.putInt("page",requested);
        if (!action.isEmpty()) tag.putString("action",action);
        PacketDistributor.sendToServer(new PipelinePackets(BlockPos.ZERO,Direction.UP,"linkEdit",tag));
        if(requested<0)onClose();
    }

    @Override
    public boolean mouseClicked(double x,double y,int button) {
        if(waiting)return true;
        if(button==0 && x>=left+10 && x<left+109 && y>=top+25 && y<top+160){
            int i=(int)(y-top-25)/27;
            if(i<rows.size()){
                var row=rows.getCompound(i);
                kind=WirelessLinker.kind(row);
                if(port!=null && port.kind()!=kind)port=null;
                name.setValue(row.getString("name"));
                if(role==Role.FOLLOW)role=Role.AUTO;
                setFocused(null);
                update();
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }

    @Override
    public boolean keyPressed(int key,int scan,int mods) {
        if(key==257 || key==335){
            submit(-1,"");
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override
    public void renderBackground(GuiGraphics g,int mx,int my,float delta) {
        super.renderBackground(g,mx,my,delta);
        GuiUtils.renderBackgroundTexture(g,GuiMekanism.BASE_BACKGROUND,4,4,left,top,270,198,256,256);
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,left+7,top+21,106,144,256,256);
        RadioDrawing.icon(g,"frequency",left+8,top+6,12);
        g.drawString(font,title,left+24,top+8,0x404040,false);
        g.drawCenteredString(font,(page+1)+"/"+pages,left+59,top+176,0x404040);
        g.drawString(font,text(data.contains("error")?data.getString("error"):"role"),left+121,top+8,data.contains("error")?0x982020:0x404040,false);
        g.drawString(font,text("resource"),left+121,top+106,0x404040,false);
        g.drawString(font,text("port"),left+121,top+136,0x404040,false);
        if(rows.isEmpty())g.drawCenteredString(font,text("none"),left+60,top+83,RadioDrawing.OFF);
        for(int i=0;i<rows.size();i++){
            var row=rows.getCompound(i);
            int x=left+10,y=top+25+i*27;
            String id=row.getString("name");
            var label=row.contains("label")?row.getString("label"):id;
            RadioDrawing.row(g,x,y,99,27,matches(row),mx>=x&&mx<x+99&&my>=y&&my<y+27);
            g.drawString(font,font.plainSubstrByWidth(label,91),x+4,y+4,0xFFFFFF);
            g.drawString(font,RadioDrawing.text(row.getString("kind")),x+4,y+15,RadioDrawing.OUT);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
