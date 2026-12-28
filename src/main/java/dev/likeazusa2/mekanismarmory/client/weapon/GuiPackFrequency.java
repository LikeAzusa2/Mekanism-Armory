package dev.likeazusa2.mekanismarmory.client.weapon;

import dev.likeazusa2.mekanismarmory.client.machine.RadioDrawing;
import dev.likeazusa2.mekanismarmory.common.pack.*;
import java.util.List;
import mekanism.api.security.SecurityMode;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.text.GuiTextField;
import mekanism.common.lib.frequency.Frequency.FrequencyIdentity;
import mekanism.common.lib.frequency.FrequencyManager;
import mekanism.common.util.text.InputValidator;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.world.item.ItemStack;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.button.MekanismImageButton;
import mekanism.client.gui.element.custom.GuiFrequencySelector;
import mekanism.common.MekanismLang;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.lib.frequency.FrequencyType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class GuiPackFrequency extends GuiMekanism<PackFrequency>
      implements GuiFrequencySelector.IGuiColorFrequencySelector<QIOFrequency>,
      GuiFrequencySelector.IItemGuiFrequencySelector<QIOFrequency, PackFrequency> {
    public GuiPackFrequency(PackFrequency menu, Inventory inv, Component title) {
        super(menu, inv, MekanismLang.QIO_FREQUENCY_SELECT.translate());
        imageWidth = 266;
        imageHeight = 193;
        titleLabelY = 5;
    }

    private enum Page { HOME, CHANNELS, CONFIRM, ADVANCED }
    private Page page=Page.HOME;
    private SecurityMode access=SecurityMode.PRIVATE;
    private FrequencyIdentity pending;
    private int selected, offset;
    private static final Ammo[] AMMO=Ammo.values();
    private static final SecurityMode[] MODES={SecurityMode.PRIVATE,SecurityMode.TRUSTED,SecurityMode.PUBLIC};
    private static final Component[] SHORT_NAMES=java.util.Arrays.stream(AMMO).map(ammo->
          Component.translatable("gui.mekanismarmory.supply."+switch(ammo) {
              case NORMAL -> "normal";
              case AP -> "armor_piercing";
              case HE -> "explosive";
              case STAR -> "starpiercer";
              case PHASE -> "nullpoint";
              case PULSE -> "pulse";
          })).toArray(Component[]::new);
    private final ItemStack[] samples=java.util.Arrays.stream(AMMO).map(Ammo::round).toArray(ItemStack[]::new);
    private final MekanismButton[] selectors=new MekanismButton[AMMO.length];
    private final MekanismButton[] rows=new MekanismButton[4];
    private MekanismButton previous,next,create,channel,unlink;
    private GuiTextField entry;
    private List<QIOFrequency> last;
    private QIOFrequency shown;

    private void send(int id) { minecraft.gameMode.handleInventoryButtonClick(menu.containerId,id); }

    private void show(Page target) {
        page=target;
        imageWidth=page==Page.HOME?266:176;
        leftPos=(width-imageWidth)/2;
        last=null;
        shown=null;
        clearWidgets();
        rebuildWidgets();
    }

    private MekanismButton button(int x,int y,int w,int h,Component label,Runnable click) {
        return addRenderableWidget(new MekanismButton(this,x,y,w,h,label,(e,mx,my)->{click.run();return true;}));
    }

    private void image(int x,int y,String icon,Component tip,Runnable click) {
        var b=addRenderableWidget(new MekanismImageButton(this,x,y,16,getButtonLocation(icon),
              (element,mx,my)->{click.run();return true;}));
        b.setTooltip(Tooltip.create(tip));
    }

    private Component clip(Component text,int width) {
        if(font.width(text)<=width)return text;
        return Component.literal(font.plainSubstrByWidth(text.getString(),width-font.width("…"))+"…");
    }

    private Component name() {
        return getFrequency()==null ? RadioDrawing.text("choose") : Component.literal(getFrequency().getName());
    }

    private Component label(PackOption option) {
        return Component.translatable(AmmoPack.LANG+option.name().toLowerCase(java.util.Locale.ROOT)+"_help");
    }

    @Override protected void addGuiElements() {
        super.addGuiElements();
        image(6,5,"back",Component.translatable("gui.back"),()->{
            if(page==Page.HOME)send(0);
            else show(page==Page.ADVANCED?Page.CHANNELS:Page.HOME);
        });
        switch(page) {
            case HOME -> home();
            case CHANNELS -> channels();
            case ADVANCED -> addRenderableWidget(new GuiFrequencySelector<>(this,21));
            case CONFIRM -> confirm();
        }
    }

    private void home() {
        addRenderableWidget(new GuiInnerScreen(this,7,24,110,162,List::of));
        addRenderableWidget(new GuiInnerScreen(this,120,24,139,162,List::of));
        channel=button(125,30,86,18,clip(name(),78),()->{
            if(getFrequency()!=null)access=getFrequency().getSecurity();
            offset=0;
            show(Page.CHANNELS);
        });
        var power=button(213,30,19,18,Component.empty(),()->send(PackOption.WIRELESS.ordinal()));
        power.setTooltip(Tooltip.create(label(PackOption.WIRELESS)));
        unlink=button(234,30,19,18,Component.literal("×"),()->{pending=null;show(Page.CONFIRM);});
        unlink.setTooltip(Tooltip.create(RadioDrawing.text("unlink")));

        for(int i=0;i<samples.length;i++) {
            int idx=i;
            var b=button(10,27+i*26,104,25,Component.empty(),()->selected=idx);
            selectors[i]=b;
            b.setButtonBackground(mekanism.client.gui.element.GuiElement.ButtonBackground.NONE);
            b.setTooltip(Tooltip.create(samples[i].getHoverName()));
        }
        for(int i=0;i<2;i++) {
            int field=i==0?2:0;
            int y=86+i*23;
            image(193,y,"minus",RadioDrawing.text("less"),()->send(20+4*selected+field));
            image(237,y,"plus",RadioDrawing.text("more"),()->send(21+4*selected+field));
            addRenderableWidget(new GuiInnerScreen(this,210,y,26,16,List::of));
        }
        for(int i=0;i<2;i++) {
            var option=i==0?PackOption.CANISTERS:PackOption.RETURN_EMPTY;
            var b=button(125,134+i*23,128,21,Component.empty(),()->send(option.ordinal()));
            b.setTooltip(Tooltip.create(label(option)));
        }
        syncHeader();
    }

    private void syncHeader() {
        shown=getFrequency();
        channel.setMessage(clip(name(),78));
        unlink.active=shown!=null;
        channel.setTooltip(Tooltip.create(shown==null?name():Component.literal(shown.getName()+" · "+shown.getOwnerName())));
    }

    private void channels() {
        var options=MODES;
        for(int i=0;i<3;i++) {
            var type=options[i];
            button(7+i*54,24,53,20,Component.empty(),()->{
                if (type!=access) { access=type; offset=0; show(Page.CHANNELS); }
            }).setTooltip(Tooltip.create(RadioDrawing.text(type.name().toLowerCase(java.util.Locale.ROOT))));
        }
        entry=addRenderableWidget(new GuiTextField(this,7,48,130,16));
        entry.setMaxLength(FrequencyManager.MAX_FREQ_LENGTH);
        entry.setInputValidator(InputValidator.LETTER_OR_DIGIT.or(InputValidator.FREQUENCY_CHARS));
        entry.setResponder(v->{offset=0; refreshRows();});
        entry.setEnterHandler(this::typed);
        create=button(139,48,30,16,Component.literal("+"),this::typed);
        create.setTooltip(Tooltip.create(RadioDrawing.text("create")));
        for(int i=0;i<4;i++) {
            int idx=i;
            rows[i]=button(7,68+i*21,162,19,Component.empty(),()->{
                if(idx+offset<filtered.size()) choose(filtered.get(idx+offset).getIdentity());
            });
        }
        previous=button(7,158,36,19,Component.literal("◀"),()->{offset-=4; refreshRows();});
        next=button(133,158,36,19,Component.literal("▶"),()->{offset+=4; refreshRows();});
        button(46,158,84,19,Component.translatable("gui.mekanismarmory.quick.advanced"),()->show(Page.ADVANCED));
        refreshRows();
    }

    private List<QIOFrequency> filtered=List.of();
    private List<QIOFrequency> cache() {
        return switch(access) {
            case PUBLIC -> menu.getPublicCache();
            case TRUSTED -> menu.getTrustedCache();
            case PRIVATE -> menu.getPrivateCache();
        };
    }

    private void refreshRows() {
        if(create==null)return;
        last=cache();
        String query=entry.getText().strip();
        filtered=query.isEmpty()?last:last.stream().filter(f->f.getName().startsWith(query)).toList();
        offset=Math.clamp(offset,0,Math.max(0,(filtered.size()-1)/4*4));
        previous.active=offset>0;
        next.active=offset+4<filtered.size();
        create.active=!query.isEmpty() && access!=SecurityMode.TRUSTED && filtered.stream().noneMatch(f->f.getName().equals(query));
        for(int i=0;i<rows.length;i++){
            var row=rows[i];
            row.visible=row.active=offset+i<filtered.size();
            if(!row.visible)continue;
            var f=filtered.get(offset+i);
            Component txt=Component.literal(f.getName()+(access==SecurityMode.PRIVATE?"":" · "+f.getOwnerName()));
            row.setMessage(clip(txt,154));
            row.setTooltip(Tooltip.create(txt));
        }
    }

    private void typed() {
        if(create.active)choose(new FrequencyIdentity(entry.getText().strip(),access,minecraft.player.getUUID()));
    }

    private void choose(FrequencyIdentity identity) {
        if(getFrequency()==null)sendSetFrequency(identity);
        else if(!identity.equals(getFrequency().getIdentity())) {
            pending=identity;
            show(Page.CONFIRM);
            return;
        }
        show(Page.HOME);
    }

    private void confirm() {
        addRenderableWidget(new GuiInnerScreen(this,7,54,162,51,()->List.of(clip(name(),152),Component.literal("↓"),
              pending==null?RadioDrawing.text("unlink"):clip(Component.literal(pending.key().toString()),152))));
        button(7,114,80,19,Component.translatable("gui.cancel"),()->show(Page.HOME));
        button(89,114,80,19,Component.translatable("gui.mekanismarmory.quick.confirm"),()->{
            if(pending==null)send(1);else sendSetFrequency(pending);
            show(Page.HOME);
        });
    }

    @Override public void containerTick() {
        super.containerTick();
        if (page==Page.HOME && getFrequency()!=shown)syncHeader();
        if (page==Page.CHANNELS && last!=cache())refreshRows();
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && page!=Page.HOME) {
            show(page==Page.ADVANCED?Page.CHANNELS:Page.HOME);
            return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }

    @Override protected void drawForegroundText(GuiGraphics g,int mx,int my) {
        if(page==Page.HOME) {
            var heading=Component.literal("AP05 · ").append(Component.translatable(AmmoPack.LANG+"wireless"));
            g.drawString(font,heading,(imageWidth-font.width(heading))/2,8,0xFF404040,false);
        } else renderTitleTextWithOffset(g,19);
        super.drawForegroundText(g,mx,my);
        if(page==Page.CHANNELS){
            int i=0;
            for(var mode:MODES) {
                int x=7+i++*54;
                RadioDrawing.icon(g,mode==SecurityMode.TRUSTED?"protected":mode.name().toLowerCase(java.util.Locale.ROOT),x+17,24,18);
                if(mode==access)g.fill(x+3,41,x+50,43,RadioDrawing.ON);
            }
        }
        if(page!=Page.HOME)return;
        var pack=menu.pack();
        var ammo=AMMO[selected];
        boolean wireless=PackOption.WIRELESS.on(pack);
        RadioDrawing.power(g,217,33,wireless);
        RadioDrawing.icon(g,"frequency",127,57,16);
        g.drawString(font,"QIO",147,61,0xFFFFFFFF,false);
        boolean ready=wireless && PackOption.ENABLED.on(pack) && getFrequency()!=null && ammo.target(pack,true)>0;
        var energy=mekanism.common.util.StorageUtils.getEnergyContainer(pack,0);
        boolean low=energy==null || energy.getEnergy()<500;
        RadioDrawing.arrow(g,170,65,38,true,ready && !low?RadioDrawing.ON:RadioDrawing.OFF,-1);
        if(ready && low)RadioDrawing.icon(g,"teleporter_needs_energy",181,57,16);
        g.drawString(font,"AP05",211,61,0xFFFFFFFF,false);
        g.renderItem(pack,236,57);
        for(int i=0;i<samples.length;i++) {
            int y=27+i*26;
            RadioDrawing.row(g,10,y,104,25,selected==i,selectors[i].isHoveredOrFocused());
            g.renderItem(samples[i],14,y+4);
            g.drawString(font,clip(font.width(samples[i].getHoverName())<=77?samples[i].getHoverName():SHORT_NAMES[i],77),33,y+8,selected==i?RadioDrawing.ON:0xFFFFFFFF,false);
        }
        for(int i=0;i<2;i++) {
            int y=90+i*23;
            g.drawString(font,clip(i==0?Component.translatable(AmmoPack.LANG+"stacks"):RadioDrawing.text("mags"),65),126,y,RadioDrawing.ON,false);
            g.drawCenteredString(font,Integer.toString(ammo.target(pack,i==0)),223,y,0xFFFFFFFF);
            var option=i==0?PackOption.CANISTERS:PackOption.RETURN_EMPTY;
            int color=option.on(pack)?RadioDrawing.ON:RadioDrawing.OFF;
            int row=134+23*i;
            RadioDrawing.icon(g,i==0?"button/fill":"button/empty",130,row+3,14);
            RadioDrawing.arrow(g,148,row+10,14,i==0,color,-1);
            g.drawString(font,clip(RadioDrawing.text(i==0?"fill":"return"),65),167,row+6,0xFFFFFFFF,false);
            RadioDrawing.power(g,236,row+5,option.on(pack));
        }
    }

    @Override public FrequencyType<QIOFrequency> getFrequencyType() { return FrequencyType.QIO; }
    @Override public PackFrequency getFrequencyContainer() { return menu; }
}
