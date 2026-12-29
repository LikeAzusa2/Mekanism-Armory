package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.*;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=MekanismArmory.MOD_ID)
public final class PipelineTuner extends Item {
    public static final int EDIT=0, COPY=1, PASTE=2, RESET=3, DIAG=4;
    public static final int SINGLE=0, NETWORK=1, AREA=2, BRUSH=3;
    public static final String[] KEYS={"display","buffer","strategy","limit","redstone","ports","rules","enabled"};
    public static final int ALL_SETTINGS=(1<<KEYS.length)-1;
    static final int MAX=2048;
    private static final Map<ServerPlayer,Session> sessions=new WeakHashMap<>();

    public PipelineTuner(Properties properties) { super(properties.stacksTo(1)); }
    public static Component tr(String key,Object... args) {
        return Component.translatable("gui.mekanismarmory.tuner."+key,args);
    }
    public static CompoundTag settings(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("tuner");
    }
    public static CompoundTag slot(CompoundTag data) { return data.getCompound("s"+data.getInt("slot")); }

    private static void save(ItemStack stack,CompoundTag data) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.put("tuner",data));
    }
    static void send(ServerPlayer p,String action,CompoundTag data) {
        PacketDistributor.sendToPlayer(p,new PipelinePackets(BlockPos.ZERO,Direction.UP,action,data));
    }
    static void note(ServerPlayer p,String key,Object... args) { p.displayClientMessage(tr(key,args),true); }

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand) {
        var stack=player.getItemInHand(hand);
        if (player instanceof ServerPlayer p && !p.isSpectator()) {
            var data=settings(stack);
            for(int i=0;i<4;i++){
                var v=data.getCompound("s"+i);
                v.remove("palette");
                v.remove("refs");
                v.putInt("count",v.getList("cells",Tag.TAG_COMPOUND).size());v.remove("cells");
            }
            data.putBoolean("wheel",p.isShiftKeyDown());
            data.putBoolean("off",hand==InteractionHand.OFF_HAND);
            send(p,"tuner",data);
        }
        return InteractionResultHolder.sidedSuccess(stack,level.isClientSide);
    }
    @Override public void appendHoverText(ItemStack stack,TooltipContext context,List<Component> lines,TooltipFlag flag) {
        var data=settings(stack);
        lines.add(tr("status",tr("m"+data.getInt("mode")),tr("r"+data.getInt("scope")),data.getInt("slot")+1));
        lines.add(tr("tip").copy().withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    public static void edit(ServerPlayer p,CompoundTag msg) {
        var stack=p.getItemInHand(msg.getBoolean("off")?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
        if (!(stack.getItem() instanceof PipelineTuner) || !p.isAlive() || p.isSpectator() || msg.sizeInBytes()>8192) return;
        var state=sessions.get(p);
        if (state!=null && state.running) {note(p,"busy");return;}
        if (msg.getBoolean("undo")) {
            if (state==null || state.tool!=stack || state.undo.isEmpty() || state.world!=p.level()) {note(p,"empty");return;}
            state.undoing=true;
            state.cancelSelection();
            state.running=true;
            state.count=state.skip=0;
            state.corner=null;
            return;
        }
        var data=settings(stack);
        for (String k:List.of("slot","mode","scope","rotation")) {
            int v=msg.getInt(k);
            if(v<0 || v>(k.equals("mode")?4:3))return;
            data.putInt(k,v);
        }
        data.putBoolean("mirror",msg.getBoolean("mirror"));
        for(int i=0;i<4;i++){
            var src=msg.getCompound("s"+i);
            if(src.isEmpty())continue;
            var dst=data.getCompound("s"+i);
            String name=src.getString("name").strip();
            if(name.length()>20 || name.chars().anyMatch(Character::isISOControl))return;
            dst.putString("name",name);
            dst.putInt("mask",src.getInt("mask")&ALL_SETTINGS);
            int[] max={3,64,6,Integer.MAX_VALUE,3,5,0,1};
            for(int j=0;j<KEYS.length;j++) {
                int v=src.getInt(KEYS[j]);
                if(v<0 || v>max[j])return;
                dst.putInt(KEYS[j],v);
            }
            data.put("s"+i,dst);
        }
        if(state!=null){state.cancelSelection();state.nonce=0;state.lastBrush=0;}
        save(stack,data);
        send(p,"tClear",new CompoundTag());
    }

    @Override public InteractionResult onItemUseFirst(ItemStack stack,UseOnContext ctx){return useOn(ctx);}
    @Override public InteractionResult useOn(UseOnContext ctx) {
        var pos=ctx.getClickedPos();
        if (!(ctx.getLevel().getBlockEntity(pos) instanceof TileEntityTransmitter tile) || PipelineRouting.kind(tile)==null)
            return InteractionResult.PASS;
        if (!(ctx.getPlayer() instanceof ServerPlayer p))return InteractionResult.SUCCESS;
        var stack=ctx.getItemInHand();
        if (!p.canInteractWithBlock(pos,1) || !allowed(p,tile,stack)) {note(p,"denied");return InteractionResult.FAIL;}
        var data=settings(stack);
        int mode=p.isShiftKeyDown()?COPY:data.getInt("mode"),scope=data.getInt("scope");
        var s=sessions.get(p);
        if(s!=null && s.running){note(p,"busy");return InteractionResult.SUCCESS;}
        if(s==null || s.world!=p.level() || s.tool!=stack){
            s=new Session(stack,p.level());sessions.put(p,s);
        }
        send(p,"tClear",new CompoundTag());
        if(mode==DIAG || mode==EDIT && (slot(data).getInt("mask")&~64)==0){
            PipelinePackets.panel(p,pos,ctx.getClickedFace(),false);
        }else{
            if(mode==COPY && slot(data).getInt("mask")==0 && p.isShiftKeyDown()){
                var preset=slot(data);
                preset.putInt("mask",ALL_SETTINGS);
                data.put("s"+data.getInt("slot"),preset);
            }
            s.click(p,tile,data,mode,scope);
        }
        return InteractionResult.SUCCESS;
    }

    static boolean allowed(ServerPlayer p,TileEntityTransmitter tile,ItemStack tool) {
        var pos=tile.getBlockPos();
        return p.isAlive() && !p.isSpectator() && p.mayBuild() && p.level().mayInteract(p,pos)
              && p.mayUseItemAt(pos,Direction.UP,tool) && IBlockSecurityUtils.INSTANCE.canAccess(p,p.level(),pos,tile)
              && Wireless.canEdit(tile,p.getUUID());
    }
    static TileEntityTransmitter tile(Level w,BlockPos pos){
        return w.hasChunkAt(pos) && w.getBlockEntity(pos) instanceof TileEntityTransmitter t
              && PipelineRouting.kind(t)!=null?t:null;
    }
    static PipeConfig config(TileEntityTransmitter t){
        var state=PipeState.find(t);
        return state==null?new PipeConfig():state.config;
    }

    static BlockPos transform(BlockPos v,int turn,boolean mirror){
        int x=mirror?-v.getX():v.getX(), z=v.getZ();
        for(int i=0;i<(turn&3);i++){int a=x;x=-z;z=a;}
        return new BlockPos(x,v.getY(),z);
    }
    static int face(int i,int turn,boolean mirror){
        Direction d=Direction.values()[i];
        if(mirror && d.getAxis()==Direction.Axis.X)d=d.getOpposite();
        if(d.getAxis().isHorizontal())for(int j=0;j<(turn&3);j++)d=d.getClockWise();
        return d.ordinal();
    }

    static PipeConfig merge(PipeConfig old,PipeConfig src,int mask,int turn,boolean mirror){
        var out=PipeConfig.read(old.write());
        if((mask&2)!=0)out.buffer=src.buffer;
        if((mask&128)!=0 && !old.wireless)out.enabled=src.enabled;
        for(int i=0;i<6;i++){
            var from=src.ports[i];
            var to=out.ports[face(i,turn,mirror)];
            if((mask&8)!=0)to.limit=from.limit;
            if((mask&16)!=0)to.redstone=from.redstone;
            if((mask&32)!=0){
                to.mode=from.mode;to.priority=from.priority;to.group=from.group;to.name=from.name;
            }
        }
        if((mask&64)!=0){
            out.rules.clear();
            for(var rule:PipeConfig.read(src.write()).rules){
                if((mask&4)==0){
                    int idx=out.rules.size();
                    rule.strategy=idx<old.rules.size()?old.rules.get(idx).strategy:0;
                }
                int bits=0;
                for(int i=0;i<6;i++)if((rule.faces&(1<<i))!=0)bits|=1<<face(i,turn,mirror);
                rule.faces=bits;
                out.rules.add(rule);
            }
            out.reserve=src.reserve;out.temp=src.temp;out.hot=src.hot;
        }
        if((mask&4)!=0 && (mask&64)==0){
            for(int i=0;i<out.rules.size();i++){
                var r=out.rules.get(i);
                r.strategy=src.rules.isEmpty()?0:src.rules.get(Math.min(i,src.rules.size()-1)).strategy;
            }
        }
        return out;
    }

    private record Change(TileEntityTransmitter tile, PipeConfig before, PipeConfig after,int display, UUID[] reserved) {}
    private static final class Session {
        final ItemStack tool;
        final Level world;
        final Deque<Change> pending=new ArrayDeque<>(), undo=new ArrayDeque<>();
        BlockPos corner,confirm;
        int mode,scope,count,skip;
        boolean running,undoing;
        // Both preview validation and writes share the server tick budget.
        private static final int BUDGET=32;
        private Runnable prepare;
        private int cursor;
        void schedule(int size,java.util.function.IntConsumer visit,Runnable finish){
            cursor=0;
            running=true;
            prepare=()->{
                int end=Math.min(size,cursor+BUDGET);
                while(cursor<end)visit.accept(cursor++);
                if(cursor==size){
                    running=false;
                    prepare=null;
                    finish.run();
                }
            };
            prepare.run();
        }
        long expires,lastBrush;
        Session(ItemStack tool,Level world){this.tool=tool;this.world=world;}
        void cancelSelection(){corner=confirm=null;pending.clear();}

        void click(ServerPlayer p,TileEntityTransmitter anchor,CompoundTag data,int action,int range){
            long now=world.getGameTime();
            BlockPos pos=anchor.getBlockPos();
            if(action!=mode || range!=scope || expires<now)cancelSelection();
            mode=action;scope=range;expires=now+400;
            if(pos.equals(confirm) && !pending.isEmpty()){
                confirm=null;
                start(p,false);
                return;
            }
            pending.clear();confirm=null;
            var preset=slot(data);
            boolean layout=action==PASTE && preset.getBoolean("layout");
            if(layout && range!=AREA){note(p,"layout");return;}
            if(action==PASTE && preset.getList("cells",Tag.TAG_COMPOUND).isEmpty()){note(p,"empty");return;}
            if(range==AREA && !layout && corner==null){
                corner=pos;mark(p,List.of(pos),0);note(p,"second");return;
            }
            BlockPos origin=corner==null?pos:corner;
            corner=null;
            var selected=new ArrayList<BlockPos>();
            int turn=data.getInt("rotation");
            boolean mirror=data.getBoolean("mirror");
            if(layout){
                for(var tag:preset.getList("cells",Tag.TAG_COMPOUND)){
                    BlockPos delta=BlockPos.of(((CompoundTag)tag).getLong("at"));
                    if(delta.distSqr(BlockPos.ZERO)>4096 || selected.size()>=MAX){note(p,"large");return;}
                    selected.add(pos.offset(transform(delta,turn,mirror)));
                }
            }else if(range==AREA){
                long volume=(Math.abs(origin.getX()-pos.getX())+1L)*(Math.abs(origin.getY()-pos.getY())+1L)*(Math.abs(origin.getZ()-pos.getZ())+1L);
                if(volume>8192 || origin.distSqr(pos)>4096){note(p,"large");return;}
                for(var v:BlockPos.betweenClosed(origin,pos)){
                    if(tile(world,v)!=null)selected.add(v.immutable());
                    if(selected.size()>MAX){note(p,"large");return;}
                }
            }else if(range==NETWORK && action!=COPY){
                var net=anchor.getTransmitter().getTransmitterNetwork();
                if(net==null)selected.add(pos);
                else if(net.getTransmitters().size()>MAX){note(p,"large");return;}
                else for(var tx:net.getTransmitters())selected.add(BlockPos.of(tx.getWorldPositionLong()));
            }else selected.add(pos);
            if(action==COPY){
                copy(p,data,origin,selected);
                return;
            }
            int mask=preset.getInt("mask");
            if(action==EDIT)mask&=~64;
            if(action==PASTE)mask&=preset.getInt("copied");
            if(mask==0){note(p,"none");return;}
            var cells=preset.getList("cells",Tag.TAG_COMPOUND);
            var palette=preset.getList("palette",Tag.TAG_COMPOUND);
            var manual=new PipeConfig();
            if(action==EDIT){
                manual.buffer=preset.getInt("buffer");
                manual.enabled=preset.getInt("enabled")==1;
                for(var port:manual.ports){
                    port.limit=preset.getInt("limit");port.redstone=preset.getInt("redstone");
                    port.mode=preset.getInt("ports");
                }
                var rule=new PipeConfig.Rule();
                rule.strategy=preset.getInt("strategy");manual.rules.add(rule);
            }
            // Translate only references internal to this layout. Groups and external endpoints stay intact.
            Map<Integer,UUID[]> reserved=new HashMap<>();
            Map<String,String> remap=new HashMap<>();
            if(layout && (mask&64)!=0){
                for(var element:preset.getList("refs",Tag.TAG_COMPOUND)){
                    var ref=(CompoundTag)element;
                    int index=ref.getInt("index"),side=ref.getInt("face");
                    if(index<0 || index>=selected.size() || side<0 || side>=6)continue;
                    String key=ref.getString("id");
                    var dest=tile(world,selected.get(index));
                    if(dest==null || !allowed(p,dest,tool) || !PipelineRouting.kind(dest).id.equals(cells.getCompound(index).getString("kind"))){
                        remap.put(key,"");
                        continue;
                    }
                    int target=face(side,turn,mirror);
                    var state=PipeState.find(dest);
                    var ids=reserved.computeIfAbsent(index,k->new UUID[6]);
                    ids[target]=state==null?UUID.randomUUID():state.ids[target];
                    remap.put(key,ids[target].toString());
                }
            }
            var ok=new ArrayList<BlockPos>();
            var bad=new ArrayList<BlockPos>();
            var denied=new ArrayList<BlockPos>();
            final int selectedMask=mask;
            var decoded=new HashMap<Integer,PipeConfig>();
            schedule(selected.size(),i->{
                var point=selected.get(i);
                var t=tile(world,point);
                if(t==null || !allowed(p,t,tool)){denied.add(point);return;}
                var kind=PipelineRouting.kind(t);
                var old=config(t);
                var src=manual;
                int display=action==RESET?0:preset.getInt("display");
                if(action==PASTE){
                    var cell=cells.getCompound(layout?i:0);
                    int idx=cell.getInt("id");
                    if(idx<0 || idx>=palette.size() || !cell.getString("kind").equals(kind.id)){
                        bad.add(point);return;
                    }
                    try{src=decoded.computeIfAbsent(idx,k->PipeConfig.read(palette.getCompound(k)));}catch(IllegalArgumentException ex){bad.add(point);return;}
                    display=cell.getInt("display");
                }
                int use=selectedMask;
                if(kind==Kind.THERMODYNAMIC_CONDUCTOR)use&=~6;
                if(use==0){bad.add(point);return;}
                var after=use==1?old:merge(old,src,use,turn,mirror);
                if((use&64)!=0 && !remap.isEmpty()){
                    for(var rule:after.rules){
                        rule.targets.replaceAll(k->remap.getOrDefault(k,k));
                        rule.overflow=remap.getOrDefault(rule.overflow,rule.overflow);
                    }
                }
                if(action==EDIT && (use&32)!=0){
                    if(!old.wireless && (use&128)==0)after.enabled=true;
                    for(int j=0;j<6;j++){
                        var dest=after.ports[j];
                        dest.name=old.ports[j].name;
                        dest.priority=old.ports[j].priority;
                        dest.group=old.ports[j].group;
                    }
                }
                if(action==RESET && old.wireless && (use&32)!=0){bad.add(point);return;}
                if((use&1)==0 && old.write().equals(after.write()))return;
                pending.add(new Change(t,old,after,(use&1)!=0?display:-1,reserved.get(i)));
                ok.add(point);
            },
            ()->{
                expires=world.getGameTime()+400;
                skip=bad.size()+denied.size();
                if(!bad.isEmpty())mark(p,bad,2);
                if(!denied.isEmpty())mark(p,denied,3);
                if(ok.isEmpty()){note(p,"done",0,skip);return;}
                mark(p,ok,1);
                if(range==NETWORK || range==AREA || layout){
                    confirm=pos;note(p,"confirm",ok.size(),skip);
                }else start(p,range==BRUSH);
            });
        }

        void copy(ServerPlayer p,CompoundTag data,BlockPos origin,List<BlockPos> points){
            var palette=new ListTag();
            var cells=new ListTag();
            var index=new HashMap<CompoundTag,Integer>();
            var preset=slot(data);
            int mask=preset.getInt("mask");
            if(mask==0){note(p,"none");return;}
            if(points.size()>460){note(p,"large");return;}
            class Capture {
                int size;
                String failure;
                void read(int i){
                    if(failure!=null)return;
                    var v=points.get(i);
                    var t=tile(world,v);
                    if(t==null || !allowed(p,t,tool)){failure="denied";return;}
                    var safe=merge(new PipeConfig(),config(t),mask,0,false).write();
                    if((mask&4)!=0 && (mask&64)==0){
                        var list=new ListTag();
                        for(var r:config(t).rules){var entry=new CompoundTag();entry.putInt("strategy",r.strategy);list.add(entry);}
                        safe.put("rules",list);
                    }
                    Integer id=index.get(safe);
                    if(id==null){id=palette.size();index.put(safe,id);palette.add(safe);size+=safe.sizeInBytes();}
                    var cell=new CompoundTag();
                    cell.putLong("at",v.subtract(origin).asLong());
                    cell.putInt("id",id);cell.putString("kind",PipelineRouting.kind(t).id);
                    cells.add(cell);
                    if(size+cells.size()*200>92000){failure="large";return;}
                }
            }
            var capture=new Capture();
            schedule(points.size(),capture::read,()->{
                if(capture.failure!=null){note(p,capture.failure);return;}
                finishCopy(p,data,points,preset,mask,palette,cells);
            });
        }

        void finishCopy(ServerPlayer p,CompoundTag data,List<BlockPos> points,CompoundTag preset,int mask,ListTag palette,ListTag cells){
            preset.remove("refs");
            if(scope==AREA && (mask&64)!=0){
                var targets=new HashSet<String>();
                for(var entry:palette){
                    for(var rule:PipeConfig.read((CompoundTag)entry).rules){
                        targets.addAll(rule.targets);
                        targets.add(rule.overflow);
                    }
                }
                var refs=new ListTag();
                for(int i=0;i<points.size();i++){
                    var t=tile(world,points.get(i));
                    if(t==null)continue;
                    var state=PipeState.find(t);
                    if(state==null)continue;
                    for(int f=0;f<6;f++){
                        String id=state.ids[f].toString();
                        if(!targets.contains(id))continue;
                        var ref=new CompoundTag();
                        ref.putString("id",id);ref.putInt("index",i);ref.putInt("face",f);
                        refs.add(ref);
                    }
                }
                preset.put("refs",refs);
            }
            preset.put("palette",palette);preset.put("cells",cells);
            preset.putBoolean("layout",scope==AREA);
            preset.putInt("copied",mask);
            data.put("s"+data.getInt("slot"),preset);
            if(data.sizeInBytes()>340000){note(p,"large");return;}
            nonce=0;
            data.putInt("mode",PASTE);
            save(tool,data);
            mark(p,points,0);
            if((mask&1)!=0){
                var query=positions(points);
                query.putLong("nonce",nonce=p.getRandom().nextLong());
                send(p,"tRead",query);
            }
            note(p,"copied",points.size());
        }
        long nonce;

        void start(ServerPlayer p,boolean brush){
            count=0;running=true;undoing=false;
            boolean append=brush && lastBrush>0 && world.getGameTime()-lastBrush<=10 && undo.size()<MAX;
            if(!append){undo.clear();send(p,"tBegin",new CompoundTag());}
            lastBrush=brush?world.getGameTime():0;
        }
        void step(ServerPlayer p){
            if(prepare!=null){
                prepare.run();
                return;
            }
            var queue=undoing?undo:pending;
            var display=new ArrayList<BlockPos>();
            int[] values=new int[BUDGET];
            for(int i=0;i<BUDGET && !queue.isEmpty();i++){
                var c=queue.removeFirst();
                var t=c.tile;
                var v=t.getBlockPos();
                if(tile(world,v)!=t || !allowed(p,t,tool)){skip++;continue;}
                var current=config(t);
                var expected=undoing?c.after:c.before;
                var target=undoing?c.before:c.after;
                if(c.before!=c.after){
                    var snapshot=current.write();
                    if(!snapshot.equals(expected.write()) || (!snapshot.equals(target.write())
                          && !PipelineRouting.apply(t,target,p.getUUID(),undoing?null:c.reserved))){skip++;continue;}
                }
                if(!undoing)undo.addFirst(c);
                if(c.display>=0){values[display.size()]=c.display;display.add(v);}
                count++;
            }
            if(!display.isEmpty()){
                var msg=positions(display);
                msg.putIntArray("values",Arrays.copyOf(values,display.size()));
                send(p,undoing?"tUndo":"tSet",msg);
            }
            if(queue.isEmpty()){
                running=undoing=false;expires=world.getGameTime()+2400;
                note(p,"done",count,skip);
            }
        }
    }
    static CompoundTag positions(List<BlockPos> positions){
        var msg=new CompoundTag();
        msg.putLongArray("points",positions.stream().mapToLong(BlockPos::asLong).toArray());
        return msg;
    }
    static void mark(ServerPlayer p,List<BlockPos> points,int color){
        var msg=positions(points);msg.putInt("color",color);send(p,"tMark",msg);
    }
    static void visuals(ServerPlayer p,CompoundTag msg){
        var s=sessions.get(p);
        if(s==null || s.nonce==0 || msg.getLong("nonce")!=s.nonce || !holding(p,s))return;
        s.nonce=0;
        var data=settings(s.tool);
        var cells=slot(data).getList("cells",Tag.TAG_COMPOUND);
        int[] arr=msg.getIntArray("values");
        if(arr.length!=cells.size())return;
        for(int i=0;i<arr.length;i++)cells.getCompound(i).putInt("display",arr[i]&3);
        save(s.tool,data);
    }
    static boolean holding(ServerPlayer p,Session s){
        return p.getMainHandItem()==s.tool || p.getOffhandItem()==s.tool;
    }
    @SubscribeEvent public static void stop(net.neoforged.neoforge.event.server.ServerStoppedEvent e){
        sessions.clear();
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e){
        var it=sessions.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();
            var p=entry.getKey();var s=entry.getValue();
            if(p==null || p.isRemoved() || p.level()!=s.world || !holding(p,s) || s.world.getGameTime()>s.expires){
                it.remove();continue;
            }
            if(s.running)s.step(p);
        }
    }
}
