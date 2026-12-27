package dev.likeazusa2.mekanismarmory.common.factory;

import mekanism.common.inventory.container.slot.InventoryContainerSlot;
import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.inventory.slot.BasicInventorySlot;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.factory.TileEntitySawingFactory;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/** Two banks, preserving every native slot index (including the virtual upgrade slots). */
public final class AlloyFactoryMenu extends MekanismTileContainer<TileEntityConfigurableMachine> {
    public int displayLimit;
    private final int[] allocations=new int[4];

    public int workers(int lane) {return (allocations[lane/6] >>> (5*(lane%6))) & 31;}

    private static int pack(FactoryTankGrouping grouping,int first,int count) {
        int packed=0;
        for(int i=0;i<6 && first+i<count;i++)packed|=Math.min(31,grouping.workers(first+i))<<(5*i);
        return packed;
    }

    public AlloyFactoryMenu(int id, Inventory inventory, TileEntityConfigurableMachine tile) {
        super(ArmoryFactories.MENU, id, inventory, tile);
        var control=FactoryControl.get(tile);
        track(mekanism.common.inventory.container.sync.SyncableInt.create(control::displayLimit,n->displayLimit=n));
        // Six lane counts per int. Only open menus receive changes.
        if(control.grouping!=null)for(int i=0;i<control.rank.lanes;i+=6) {
            int first=i;
            track(mekanism.common.inventory.container.sync.SyncableInt.create(
                  ()->pack(control.grouping,first,control.rank.lanes),value->allocations[first/6]=value));
        }
    }

    public boolean saw() {
        return tile instanceof TileEntitySawingFactory || extension()!=null && extension().dual();
    }

    public FactoryExtension extension() {return FactoryExtension.of(tile.getBlockState().getBlock());}
    public int lanes() {return FactoryControl.get(tile).progress.length;}

    public int width() {
        return Math.max(210, columns() * 19 + 42);
    }

    private int columns() {
        return lanes() / 2;
    }

    public int laneX(int lane) {
        return 27 + (width() - 42 - columns() * 19) / 2 + lane % columns() * 19;
    }

    public int laneY(int lane) {
        return 14 + lane / columns() * (saw() ? 65 : 62);
    }

    @Override
    public int getInventoryYOffset() {
        if (extension()!=null) return 150+(saw()?8:0)+(extension().fluid()?9:0)+(extension().shared()>0?9:0);
        return saw() ? 156 : ((TileEntityFactory<?>)tile).hasSecondaryResourceBar() ? 158 : 148;
    }

    @Override
    public int getInventoryXOffset() {
        return (width() - 160) / 2;
    }

    @Override
    protected Slot addSlot(Slot slot) {
        // Mek positions the first input at x=27 and the two utility slots at x=7.
        if (slot instanceof InventoryContainerSlot machine && slot.x >= 27 && machine.getInventorySlot() instanceof BasicInventorySlot backing) {
            int lane = (slot.x - 27) / 19;
            int offset = switch (slot.y) {
                case 13 -> 0;
                case 70 -> 42;
                case 57 -> saw() ? 26 : 42;
                case 77 -> 44;
                default -> -1;
            };
            if (extension()!=null && (slot.y==71 || slot.y==102)) {
                slot = new InventoryContainerSlot(backing,7,slot.y==71?57:81,machine.getSlotType(),
                      machine.getSlotOverlay(),machine::addWarnings,backing::setStackUnchecked);
            } else if (offset >= 0 && lane < lanes()) {
                slot = new InventoryContainerSlot(backing, laneX(lane), laneY(lane) + offset, machine.getSlotType(),
                      machine.getSlotOverlay(), machine::addWarnings, backing::setStackUnchecked);
            }
        }
        return super.addSlot(slot);
    }
}
