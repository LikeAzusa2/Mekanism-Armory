package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.factory.AlloyFactoryMenu;
import mekanism.api.recipes.cache.CachedRecipe.OperationTracker.RecipeError;
import mekanism.client.gui.GuiConfigurableTile;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import mekanism.client.SpecialColors;
import mekanism.client.gui.element.GuiSideHolder;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.button.MekanismImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import mekanism.client.gui.element.GuiDumpButton;
import mekanism.client.gui.element.bar.GuiChemicalBar;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.progress.GuiProgress;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.client.gui.element.tab.GuiSortingTab;
import mekanism.common.inventory.warning.WarningTracker.WarningType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class GuiAlloyFactory extends GuiConfigurableTile<TileEntityConfigurableMachine, AlloyFactoryMenu> {
    private MekanismButton batch,antenna,sort;
    private int shown;
    GuiFactoryWireless wireless;

    public void channels(BlockPos pos,CompoundTag tag) {
        if(wireless!=null && pos.equals(tile.getBlockPos()) && tag.getInt("menu")==menu.containerId)
            wireless.receive(tag);
    }

    CompoundTag settings=new CompoundTag();

    static Component controlText(String key,Object... args) {
        return Component.translatable("gui.mekanismarmory.factory."+key,args);
    }

    void command(String command,CompoundTag data) {
        PipelinePackets.factory(tile.getBlockPos(),menu.containerId,command,data);
    }

    public void receive(BlockPos pos,CompoundTag data) {
        if (!pos.equals(tile.getBlockPos()) || data.getInt("menu")!=menu.containerId || batch==null)return;
        settings=data;
        if(wireless!=null && data.getString("reply").equals("port"))wireless.acknowledged(data.getBoolean("accepted"));
        displayLimit(data.getInt("effective"));
        batch.active=data.getBoolean("edit");
        if(sort!=null) {
            sort.active=batch.active;
            boolean on=data.getBoolean("sorting");
            boolean grouped=menu.extension().groupedInputs();
            sort.setMessage(Component.literal(grouped ? (on?"Σ":"⇄") : (on?"⇄":"–")));
            sort.setTooltip(Tooltip.create(grouped?ChannelPicker.text("port_tip"):controlText("sort")));
        }
        if(antenna!=null) {
            antenna.active=data.getBoolean("radio");
            antenna.setTooltip(Tooltip.create(controlText(antenna.active?"radio":"private")));
        }
    }

    private void displayLimit(int value) {
        if(value<1 || shown==value)return;
        shown=value;
        batch.setMessage(Component.literal(value>=1024?(value/1024)+"K":"×"+value));
        boolean instant=menu.extension()!=null && menu.extension().instant();
        batch.setTooltip(Tooltip.create(controlText(instant?(value==4096?"capped":"instant"):"batch",value)));
    }

    @Override public void containerTick() {
        super.containerTick();
        if(wireless!=null && !getWindows().isEmpty() && getWindows().iterator().next()==wireless)wireless.poll();
        if(batch!=null)displayLimit(menu.displayLimit);
    }

    private MekanismButton control(int y,String title,String tip,Runnable click) {
        if(title.isEmpty()) {
            var icon=ResourceLocation.fromNamespaceAndPath("mekanism","gui/frequency.png");
            var image=addRenderableWidget(new MekanismImageButton(this,imageWidth+4,y,18,18,16,16,icon,
                  (e,x,my)->{click.run();return true;},null));
            image.setTooltip(Tooltip.create(controlText(tip)));
            return image;
        }
        var button=addRenderableWidget(new MekanismButton(this,imageWidth+3,y,20,19,Component.literal(title),
              (e,x,my)->{click.run();return true;},null));
        button.setTooltip(Tooltip.create(controlText(tip,1)));
        return button;
    }

    private void addControls() {
        var ctrl=FactoryControl.get(tile);
        boolean wireless=ctrl.radio.supports(FactoryRadio.Port.POWER);
        int rows=1+(wireless?1:0);
        addRenderableWidget(GuiSideHolder.create(this,imageWidth,61,5+rows*21,false,true,SpecialColors.TAB_FACTORY_SORT));
        batch=control(64,"×1","batch",()->addWindow(new GuiFactoryProcessing(this,ctrl)));
        batch.active=false;
        if (wireless) {
            antenna=control(85,"","radio",()->addWindow(GuiFactoryWireless.home(this,ctrl,null)));
            antenna.active=false;
        }
        command("query",new CompoundTag());
    }

    public GuiAlloyFactory(AlloyFactoryMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = menu.width();
        imageHeight = menu.getInventoryYOffset() + 81;
        titleLabelY = 4;
        inventoryLabelX = menu.getInventoryXOffset();
        inventoryLabelY = menu.getInventoryYOffset() - 10;
        dynamicSlots = true;
    }

    @Override
    protected void addGuiElements() {
        super.addGuiElements();
        addControls();
        if (!(this.tile instanceof TileEntityFactory<?> tile)) {
            addMoreWidgets();
            return;
        }
        addRenderableWidget(new GuiSortingTab(this, tile));
        addRenderableWidget(new GuiEnergyTab(this, tile.getEnergyContainer(), tile::getLastUsage));
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.getEnergyContainer(), imageWidth - 12, 16, menu.saw() ? 120 : 114))
              .warning(WarningType.NOT_ENOUGH_ENERGY, tile.getWarningCheck(RecipeError.NOT_ENOUGH_ENERGY, 0));
        if (tile instanceof TileEntityItemStackChemicalToItemStackFactory chemical) {
            addRenderableWidget(new GuiChemicalBar(this,GuiChemicalBar.getProvider(chemical.getChemicalTank(),tile.getChemicalTanks(null)),
                  7,138,imageWidth-38,4,true)).warning(WarningType.NO_MATCHING_RECIPE,tile.getWarningCheck(RecipeError.NOT_ENOUGH_SECONDARY_INPUT,0));
            addRenderableWidget(new GuiDumpButton<>(this,chemical,imageWidth-28,138));
        }
        for (int lane = 0; lane < tile.progress.length; lane++) {
            int index = lane;
            ProgressType type = menu.saw() ? ProgressType.BI : ProgressType.DOWN;
            int x = menu.laneX(lane) + (16 - type.getWidth()) / 2;
            int y = menu.laneY(lane) + (menu.saw() ? 18 : 19);
            addRenderableWidget(new GuiProgress(() -> tile.getScaledProgress(1, index), type, this, x, y))
                  .recipeViewerCategory(tile)
                  .warning(WarningType.INPUT_DOESNT_PRODUCE_OUTPUT, tile.getWarningCheck(RecipeError.INPUT_DOESNT_PRODUCE_OUTPUT, index));
        }
    }

    private void addMoreWidgets() {
        var control=FactoryControl.get(tile);
        var machine=(FactoryControl.More)tile;
        addRenderableWidget(new GuiEnergyTab(this,control.power,machine::getLastUsage));
        addRenderableWidget(new GuiVerticalPowerBar(this,control.power,imageWidth-12,16,114));
        sort=control(37,"⇄","sort",()->{
            if(control.grouping!=null)addWindow(new GuiFactoryProcessing(this,control));
            else command("sort",new CompoundTag());
        });
        sort.active=false;
        var tanks=tile.getChemicalTanks(null);
        var spec=control.extension;
        for(int lane=0;lane<menu.lanes();lane++) {
            int index=lane,x=menu.laneX(lane),y=menu.laneY(lane);
            ProgressType type=menu.saw()?ProgressType.BI:ProgressType.DOWN;
            addRenderableWidget(new GuiProgress(()->(double)control.progress[index]/Math.max(1,machine.getTicksRequired()),
                  type,this,x+(16-type.getWidth())/2,y+(menu.saw()?18:19)));
            for(int k=0;k<spec.chemicals();k++) {
                boolean input=spec.instant() && k==0 || spec.process().equals("crystallizing");
                addRenderableWidget(new GuiChemicalBar(this,GuiChemicalBar.getProvider(tanks.get(lane*spec.chemicals()+k),tanks),
                      x,y+(input?0:42),16,16,true));
            }
        }
        int bottom=menu.saw()?145:138;
        if(spec.shared()>0) {
            int width=(imageWidth-20)/spec.shared();
            for(int k=0;k<spec.shared();k++)
                addRenderableWidget(new GuiChemicalBar(this,GuiChemicalBar.getProvider(tanks.get(tanks.size()-spec.shared()+k),tanks),
                      7+k*width,bottom,width-2,6,true));
            bottom+=9;
        }
        if(spec.fluid()) {
            var fluids=tile.getFluidTanks(null);
            addRenderableWidget(new mekanism.client.gui.element.bar.GuiFluidBar(this,
                  mekanism.client.gui.element.bar.GuiFluidBar.getProvider(fluids.getFirst(),fluids),7,bottom,imageWidth-22,6,true));
        }
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        if(menu.extension()!=null && menu.extension().groupedInputs()) {
            for(int i=0;i<menu.lanes();i++) {
                int lanes=menu.workers(i);
                if(lanes<=1)continue;
                int x=menu.laneX(i),y=menu.laneY(i)+24;
                graphics.fill(x-1,y-1,x+17,y+9,0xE1203030);
                graphics.drawCenteredString(font,"×"+lanes,x+8,y,0x75FFE2);
            }
        }
        renderTitleText(graphics);
        renderInventoryText(graphics, imageWidth);
        super.drawForegroundText(graphics, mouseX, mouseY);
    }
}
