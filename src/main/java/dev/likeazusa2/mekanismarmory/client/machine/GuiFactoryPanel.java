package dev.likeazusa2.mekanismarmory.client.machine;

import static dev.likeazusa2.mekanismarmory.client.machine.GuiAlloyFactory.controlText;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio.Port;
import java.util.EnumMap;
import java.util.List;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.text.GuiTextField;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;

final class GuiFactoryPanel extends GuiWindow {
    private final GuiAlloyFactory screen;
    private final EnumMap<Port,GuiTextField> fields=new EnumMap<>(Port.class);

    GuiFactoryPanel(GuiAlloyFactory screen,FactoryControl control,CompoundTag settings) {
        super(screen,(screen.getXSize()-202)/2,16,202,
              Math.max(112,48+21*(int)java.util.Arrays.stream(Port.values()).filter(control.radio::supports).count()),WindowType.UNSPECIFIED);
        this.screen=screen;
        int y=relativeY+21;
        for(var port:Port.values()) {
            if(!control.radio.supports(port))continue;
            addChild(new GuiInnerScreen(screen,relativeX+7,y,75,18,()->List.of(controlText(port.key))).padding(4));
            var field=new GuiTextField(screen,this,relativeX+85,y,110,18);
            field.setMaxLength(24);
            field.setText(settings.getString(port.key));
            field.setEnterHandler(this::apply);
            fields.put(port,field);
            addChild(field);
            y+=21;
        }
        addChild(new MekanismButton(screen,relativeX+7,relativeY+height-25,188,19,controlText("apply"),(e,x,my)->{
            apply();
            return true;
        },null));
    }

    private void apply() {
        var data=new CompoundTag();
        fields.forEach((port,field)->data.putString(port.key,field.getText().strip()));
        screen.command("wireless",data);
        close();
    }

    @Override public void renderForeground(GuiGraphics g,int mx,int my) {
        super.renderForeground(g,mx,my);
        drawTitleText(g,controlText("radio"),6);
    }
}
