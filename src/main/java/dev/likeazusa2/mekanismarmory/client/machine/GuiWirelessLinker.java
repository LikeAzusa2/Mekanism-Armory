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
    private int left, top;
    private EditBox name;
    private GuiPipelineButton resource, mode, socket;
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
    }

    @Override
    protected void init() {
        left = (width - 246) / 2;
        top = (height - 166) / 2;
        String value = name == null ? data.getString("name") : name.getValue();
        name = addRenderableWidget(new EditBox(font, left+121, top+24, 116, 16, text("name")));
        name.setMaxLength(24);
        name.setValue(value);
        name.setHint(text("generate"));
        resource = button(56, () -> {
            kind = kind == null ? Kind.values()[0] : kind.ordinal()+1 == Kind.values().length ? null : Kind.values()[kind.ordinal()+1];
            port = null;
            update();
        });
        mode = button(86, () -> {
            role = switch (role) {
                case AUTO -> Role.SEND;
                case SEND -> Role.RECEIVE;
                case RECEIVE, FOLLOW -> Role.CHANNEL;
                case CHANNEL -> Role.AUTO;
            };
            port = null;
            update();
        });
        socket = button(116, () -> {
            int i = port == null ? 0 : port.ordinal()+1;
            while (i < Port.values().length && kind != null && Port.values()[i].kind() != kind) i++;
            port = i == Port.values().length ? null : Port.values()[i];
            if (port != null) role = port.sends() ? Role.SEND : Role.RECEIVE;
            update();
        });
        addRenderableWidget(new GuiPipelineButton(left+9, top+140, 20, 17, Component.literal("<"), () -> submit(page-1))).active = page > 0;
        addRenderableWidget(new GuiPipelineButton(left+90, top+140, 20, 17, Component.literal(">"), () -> submit(page+1))).active = page+1 < pages;
        addRenderableWidget(new GuiPipelineButton(left+120, top+140, 54, 17, text("reset"), () -> {
            name.setValue("");
            kind = null;
            port = null;
            role = Role.AUTO;
            update();
        }));
        addRenderableWidget(new GuiPipelineButton(left+177, top+140, 61, 17, text("save"), () -> submit(-1)).accent(RadioDrawing.ON));
        update();
    }

    private GuiPipelineButton button(int y, Runnable action) {
        return addRenderableWidget(new GuiPipelineButton(left+120, top+y, 118, 16, Component.empty(), action));
    }

    private void update() {
        resource.setMessage(kind == null ? text("any") : RadioDrawing.text(kind.id));
        mode.setMessage(text(role.name()));
        socket.setMessage(port == null ? text("any") : Component.translatable("gui.mekanismarmory.factory." + port.key));
    }

    private void submit(int requested) {
        if (waiting) return;
        waiting = true;
        var tag = new CompoundTag();
        tag.putLong("token", data.getLong("token"));
        tag.putString("name", name.getValue());
        tag.putString("kind", kind == null ? "" : kind.id);
        tag.putString("role", role.name());
        tag.putString("port", port == null ? "" : port.key);
        if (requested >= 0) tag.putInt("page", requested);
        PacketDistributor.sendToServer(new PipelinePackets(BlockPos.ZERO, Direction.UP, "linkEdit", tag));
        if (requested < 0) onClose();
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && x >= left+10 && x < left+109 && y >= top+25 && y < top+130) {
            int i = (int)(y-top-25)/21;
            if (i < rows.size()) {
                var row = rows.getCompound(i);
                name.setValue(row.getString("name"));
                kind = WirelessLinker.kind(row);
                port = null;
                update();
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 257 || key == 335) {
            submit(-1);
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        super.renderBackground(g,mx,my,delta);
        GuiUtils.renderBackgroundTexture(g, GuiMekanism.BASE_BACKGROUND,4,4,left,top,246,166,256,256);
        GuiUtils.renderBackgroundTexture(g, GuiInnerScreen.SCREEN,32,32,left+7,top+21,106,114,256,256);
        RadioDrawing.icon(g,"frequency",left+8,top+6,12);
        g.drawString(font,title,left+24,top+8,0x404040,false);
        g.drawCenteredString(font,(page+1)+"/"+pages,left+59,top+145,0xFFFFFF);
        g.drawString(font,text("name"),left+121,top+10,0x404040,false);
        g.drawString(font,text("resource"),left+121,top+45,0x404040,false);
        g.drawString(font,text("role"),left+121,top+75,0x404040,false);
        g.drawString(font,text("port"),left+121,top+105,0x404040,false);
        if (rows.isEmpty()) g.drawCenteredString(font,text("none"),left+60,top+73,RadioDrawing.OFF);
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            int x = left+10, y = top+25+i*21;
            String id = row.getString("name");
            var label = row.contains("label") ? row.getString("label") : id;
            RadioDrawing.row(g,x,y,99,21,id.equals(name.getValue()) && kind == WirelessLinker.kind(row),
                  mx >= x && mx < x+99 && my >= y && my < y+21);
            g.drawString(font,font.plainSubstrByWidth(label,91),x+4,y+1,0xFFFFFF);
            g.drawString(font,RadioDrawing.text(row.getString("kind")),x+4,y+11,RadioDrawing.OUT);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
