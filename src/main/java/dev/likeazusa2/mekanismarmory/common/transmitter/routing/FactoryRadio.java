package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.factory.*;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.*;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class FactoryRadio {
    public enum Port {
        INPUT, OUTPUT, POWER, CHEMICAL, EXTRA, SECONDARY, FLUID, GAS_OUTPUT, FLUID_OUTPUT;
        // Each transport kind has its own endpoint, with up to six virtual faces.
        int face() {return switch(this) {
            case FLUID -> 0;
            case GAS_OUTPUT, FLUID_OUTPUT -> 1;
            default -> ordinal();
        };}
        public final String key=name().toLowerCase(Locale.ROOT);
        public boolean sends() {return this==OUTPUT || this==SECONDARY || this==GAS_OUTPUT || this==FLUID_OUTPUT;}
        public Kind kind() {
            return switch(this) {
                case POWER -> Kind.UNIVERSAL_CABLE;
                case CHEMICAL,GAS_OUTPUT -> Kind.PRESSURIZED_TUBE;
                case FLUID,FLUID_OUTPUT -> Kind.MECHANICAL_PIPE;
                default -> Kind.LOGISTICAL_TRANSPORTER;
            };
        }
    }
    private final FactoryControl control;
    private final TileEntityConfigurableMachine tile;
    private final String[] names=new String[Port.values().length];
    private final List<Endpoint> endpoints=new ArrayList<>();
    private UUID owner;
    private int cursor,mediaCursor,delay,probesLeft;
    private int sentTick=-1,receivedTick=-1,received;
    private long retry;
    public FactoryRadio(FactoryControl control) {
        this.control=control;
        tile=control.tile;
        Arrays.fill(names,"");
    }
    int tier() {return control.rank.ordinal()-1;}
    public boolean supports(Port port) {
        return tier()>0 && switch (port) {
            case CHEMICAL -> tile instanceof AlloyChemicalFactory || control.extension!=null && (control.extension.shared()>0
                  || control.extension.instant() || control.extension.process().equals("crystallizing"));
            case FLUID -> control.extension!=null && control.extension.fluid() && !control.extension.process().equals("liquifying");
            case FLUID_OUTPUT -> control.extension!=null && control.extension.process().equals("liquifying");
            case GAS_OUTPUT -> control.extension!=null && (control.extension.shared()==2 || control.extension.chemicals()>0
                  && !control.extension.process().equals("crystallizing"));
            case EXTRA -> ((FactoryControl.Access)tile).armory$extra()!=null;
            case INPUT -> !control.inputs.isEmpty();
            case OUTPUT -> !control.outputs.isEmpty();
            case SECONDARY -> tile instanceof mekanism.common.tile.factory.TileEntitySawingFactory || control.extension!=null && control.extension.dual();
            default -> true;
        };
    }
    public boolean canEdit(UUID actor) {return owner==null || owner.equals(actor);}
    public String name(Port port) {return names[port.ordinal()];}
    // Compare the edited row only. Other ports may have changed while the picker was open.
    public boolean configurePort(UUID actor,Port port,String expected,String value) {
        if (!supports(port) || !canEdit(actor) || !name(port).equals(expected)) return false;
        var merged=new CompoundTag();
        write(merged);
        merged.putString(port.key,value);
        return configure(actor,merged);
    }

    public boolean configure(UUID actor,CompoundTag tag) {
        if (actor==null || !canEdit(actor) || tier()<1 || !(tile.getLevel() instanceof ServerLevel)) return false;
        for (var port:Port.values()) {
            String value=tag.getString(port.key);
            if (value.length()>24 || !value.isEmpty() && (!supports(port) || value.isBlank() || value.chars().anyMatch(Character::isISOControl))) return false;
        }
        leave(true);
        assign(actor,tag);
        join();
        tile.setChanged();
        return true;
    }
    private void assign(UUID actor,CompoundTag tag) {
        owner=null;
        for(var port:Port.values()) {
            String name=actor!=null && supports(port)?tag.getString(port.key):"";
            names[port.ordinal()]=name;
            if(!name.isEmpty()) owner=actor;
        }
        delay=0;retry=0;
    }
    public void write(CompoundTag tag) {
        if(owner==null)return;
        tag.putUUID("radioOwner",owner);
        for(var p:Port.values())tag.putString(p.key,name(p));
    }
    public void read(CompoundTag tag) {
        leave(false);
        assign(tag.hasUUID("radioOwner")?tag.getUUID("radioOwner"):null,tag);
    }
    public void leave(boolean remove) {
        for(var ep:endpoints)Wireless.leaveFactory(ep);
        endpoints.clear();
        if(remove && owner!=null)WirelessDirectory.forgetFactory(tile);
    }

    private void join() {
        if (owner==null) return;
        for(var p:Port.values()) {
            String name=name(p);
            if(name.isEmpty())continue;
            Endpoint ep=find(owner,p.kind().id,name);
            if(ep==null) {
                ep=new Endpoint(p.kind(),name);
                endpoints.add(ep);
            }
            ep.add(p);
        }
        for(var ep:endpoints) {
            Wireless.joinFactory(ep);
            WirelessDirectory.rememberFactory(ep);
        }
    }

    Endpoint find(UUID actor,String kind,String name) {
        if(!actor.equals(owner)) return null;
        for(var ep:endpoints) if(ep.kind.id.equals(kind) && ep.name.equals(name)) return ep;
        return null;
    }

    public void tick() {
        if (owner==null || !(tile.getLevel() instanceof ServerLevel level))return;
        if(endpoints.isEmpty())join();
        if (name(Port.OUTPUT).isEmpty() && name(Port.SECONDARY).isEmpty() && name(Port.GAS_OUTPUT).isEmpty() && name(Port.FLUID_OUTPUT).isEmpty() || level.getGameTime()<retry) return;
        int n=control.outputs.size();
        int now=level.getServer().getTickCount();
        if (sentTick==now)return;
        sentTick=now;
        int budget=control.rate();
        probesLeft=16;
        boolean sent=sendMedia();
        probesLeft=32;
        int first=cursor;
        boolean saw=tile instanceof mekanism.common.tile.factory.TileEntitySawingFactory || control.extension!=null && control.extension.dual();
        for(int i=0;i<n && budget>0;i++) {
            int index=(first+i)%n;
            var slot=control.outputs.get(index);
            if (slot.isEmpty())continue;
            var port=saw && index%2==1?Port.SECONDARY:Port.OUTPUT;
            var ep=find(owner,Kind.LOGISTICAL_TRANSPORTER.id,name(port));
            if (ep==null)continue;
            var stack=slot.getStack();
            int moved=ep.send(index,stack,Math.min(budget,stack.getCount()));
            if (moved>0) {
                slot.shrinkStack(moved,Action.EXECUTE);
                budget-=moved;
                cursor=(index+1)%n;
                sent=true;
            }
            if (probesLeft==0) {
                cursor=(index+1)%n;
                break;
            }
        }
        delay=sent?0:Math.min(10,delay+2);
        retry=level.getGameTime()+delay;
    }

    private boolean sendMedia() {
        if(control.extension==null)return false;
        var tier=tier()==2?dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier.SINGULARITY:
              dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier.PHASE;
        if(!name(Port.FLUID_OUTPUT).isEmpty()) {
            var endpoint=find(owner,Port.FLUID_OUTPUT.kind().id,name(Port.FLUID_OUTPUT));
            var tank=tile.getFluidTanks(null).getFirst();
            if(endpoint==null || tank.isEmpty())return false;
            int moved=endpoint.send(0,tank.getFluid(),Math.min(tier.fluidPull.get(),tank.getFluidAmount()));
            if(moved>0)tank.shrinkStack(moved,Action.EXECUTE);
            return moved>0;
        }
        if(name(Port.GAS_OUTPUT).isEmpty())return false;
        var endpoint=find(owner,Port.GAS_OUTPUT.kind().id,name(Port.GAS_OUTPUT));
        if(endpoint==null)return false;
        int count=endpoint.products.size();
        for(int i=0;i<count && probesLeft>0;i++) {
            int index=mediaCursor;
            mediaCursor=(mediaCursor+1)%count;
            var tank=endpoint.products.get(index);
            if(tank.isEmpty())continue;
            int amount=(int)Math.min(Integer.MAX_VALUE,Math.min(tier.chemicalPull.get(),tank.getStored()));
            int moved=endpoint.send(index,tank.getStack(),amount);
            if(moved>0) {
                tank.shrinkStack(moved,Action.EXECUTE);
                return true;
            }
        }
        return false;
    }

    final class Endpoint {
        final Kind kind;
        final String name;
        final PipeState state=new PipeState();
        final EnumSet<Port> ports=EnumSet.noneOf(Port.class);
        final TileEntityConfigurableMachine host=tile;
        private final int[] next;
        private FactoryChemicalInput intake;
        private final List<mekanism.api.chemical.IChemicalTank> products=new ArrayList<>();
        Endpoint(Kind kind,String name) {
            this.kind=kind;
            this.name=name;
            if(kind==Kind.PRESSURIZED_TUBE && control.extension!=null) {
                var spec=control.extension;
                var tanks=tile.getChemicalTanks(null);
                var inputs=new ArrayList<mekanism.api.chemical.IChemicalTank>();
                for(int i=0;i<tanks.size();i++) {
                    boolean input=switch(spec.process()) {
                        case "washing","centrifuging" -> i%2==0;
                        case "pressurised_reacting" -> i==0;
                        case "dissolving" -> i==tanks.size()-1;
                        case "oxidizing","pigment_extracting" -> false;
                        default -> true;
                    };
                    (input?inputs:products).add(tanks.get(i));
                }
                intake=new FactoryChemicalInput(inputs);
            }
            next=new int[Math.max(1,Math.max(products.size(),control.outputs.size()))];
            state.owner=owner;
            state.config.enabled=state.config.wireless=true;
            state.config.frequency=name;
        }
        int tier() {return FactoryRadio.this.tier();}
        int remainingItems() {
            int tick=host.getLevel().getServer().getTickCount();
            if(receivedTick!=tick) {receivedTick=tick;received=0;}
            return Math.max(0,control.rate()-received);
        }
        void add(Port port) {
            ports.add(port);
            var face=state.config.ports[port.face()];
            face.mode=port.sends()?1:3;
            face.name=tile.getBlockState().getBlock().getDescriptionId().replace("block.mekanismarmory.","")+" / "+port.key;
            if(!port.sends()) state.output=true;
            String id=tile.getLevel().dimension().location()+"/"+tile.getBlockPos().asLong()+"/"+port.key;
            state.ids[port.face()]=UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        boolean online() {
            return state.channel!=null && !host.isRemoved() && host.getLevel() instanceof ServerLevel level
                  && level.shouldTickBlocksAt(host.getBlockPos()) && level.getChunkSource().getChunkNow(host.getBlockPos().getX()>>4,host.getBlockPos().getZ()>>4)!=null;
        }
        boolean reaches(BlockEntity other,int otherTier) {
            return other!=host && (other.getLevel()==host.getLevel() || tier()==2 && otherTier==2);
        }
        Object handler(int face) {
            if(kind==Kind.MECHANICAL_PIPE)return host.getFluidTanks(null).getFirst();
            if(kind==Kind.PRESSURIZED_TUBE)return host instanceof AlloyChemicalFactory f?f.getChemicalTank():intake;
            if (face==Port.POWER.ordinal()) return control.power;
            return face==Port.EXTRA.ordinal()?extra:main;
        }
        private final Slots main=new Slots(false),extra=new Slots(true);
        private class Slots implements net.neoforged.neoforge.items.IItemHandler {
            final boolean auxiliary;
            Slots(boolean extra) {auxiliary=extra;}
            private IInventorySlot slot(int i) {
                return auxiliary?((FactoryControl.Access)tile).armory$extra():control.inputs.get(i);
            }
            public int getSlots(){return auxiliary?1:control.inputs.size();}
            public int getSlotLimit(int i){return slot(i).getLimit(ItemStack.EMPTY);}
            public ItemStack getStackInSlot(int i){return slot(i).getStack();}
            public boolean isItemValid(int i,ItemStack stack){return slot(i).isItemValid(stack);}
            public ItemStack extractItem(int i,int amount,boolean simulate){return ItemStack.EMPTY;}
            public ItemStack insertItem(int i,ItemStack stack,boolean simulate) {
                var rest=slot(i).insertItem(stack,simulate?Action.SIMULATE:Action.EXECUTE,AutomationType.EXTERNAL);
                if(!simulate)received+=stack.getCount()-rest.getCount();
                return rest;
            }
        }
        int send(int slot,Object item,int count) {
            if (!online())return 0;

            var routes=Wireless.factoryTargets(this);
            var targets=routes.ends;
            int n=targets.size();
            if(n==0)return 0;
            int start=(n>=16?routes.nextReceiver:next[slot])%n;
            int tick=host.getLevel().getServer().getTickCount();
            int probes=Math.min(n,Math.min(16,probesLeft));
            for(int i=0;i<probes;i++) {
                probesLeft--;
                var end=targets.get((start+i)%n);
                if (!end.valid(this) || end.destination().equals(host.getBlockPos()) && end.host().getLevel()==host.getLevel()) continue;
                long amount=Math.min(count,RouteEngine.remaining(end));
                if(amount<=0)continue;
                var handler=end.handler(kind);
                if(handler==null)continue;
                long moved=RouteEngine.wirelessInsert(end,handler,new Shipment(Direction.UP,item,amount),false);
                if(moved<=0)continue;
                end.state().count(end.side().ordinal(),moved,false);
                end.state().countWireless(tick,moved);
                state.countWireless(tick,moved);
                if (state.channel != null) state.channel.delivered(host.getLevel().getServer(), tick);
                next[slot]=routes.nextReceiver=(start+i+1)%n;
                return (int)moved;
            }
            next[slot]=routes.nextReceiver=(start+probes)%n;
            return 0;
        }
    }
}
