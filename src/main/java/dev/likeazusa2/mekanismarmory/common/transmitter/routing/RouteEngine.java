package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeConfig.Rule;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineRouting.End;
import java.util.*;
import mekanism.common.block.attribute.Attribute;
import mekanism.common.content.network.FluidNetwork;
import mekanism.common.content.network.ChemicalNetwork;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.TransporterUtils;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;

final class RouteEngine {
    private RouteEngine() {}

    // Wireless pairs work without a hand-written catch-all. Never append it after custom filters.
    static final Rule AUTO = new Rule();
    static { AUTO.strategy=1; }

    private static Rule ruleAt(PipeConfig cfg,int index) {
        return cfg.wireless && cfg.rules.isEmpty() ? AUTO : cfg.rules.get(index);
    }

    private record Medium(long tick, Shipment sample) {}
    private static final Map<Object,Medium> MEDIA = new WeakHashMap<>();

    private record Choice(End end, Object handler, int weight, int position, double score, long available, long needed) {}
    private record Step(Choice choice, long amount) {}
    private record Plan(int index, List<Step> steps, long amount, boolean buffer) {}

    private static long allowance(TileEntityTransmitter tile, PipeState state, int side) {
        state.budget(tile.getLevel(),tile);
        if (!state.allowed(side)) return 0;
        var t = ArmoryPipelines.tier(tile);
        long base = switch (PipelineRouting.kind(tile)) {
            case UNIVERSAL_CABLE -> t.energy.get();
            case PRESSURIZED_TUBE -> t.chemicalPull.get();
            case MECHANICAL_PIPE -> t.fluidPull.get();
            case LOGISTICAL_TRANSPORTER -> state.config.wireless ? 1024L << Wireless.tier(tile) : 64L;
            default -> 0L;
        };
        long cap = state.config.ports[side].limit;
        return Math.max(0,(cap == 0 ? base : Math.min(cap,base))-state.used[side]);
    }

    static int match(TileEntityTransmitter tile, PipeConfig config, Shipment batch) {
        if (config.wireless && config.rules.isEmpty()) return 0;
        for (int i=0;i<config.rules.size();i++)
            if (batch.matches(config.rules.get(i),tile.getLevel().registryAccess())) return i;
        return -1;
    }

    static long remaining(End end) {
        if (end.factory()==null) return allowance(end.tile(),end.state(),end.side().ordinal());
        var ep=end.factory();
        var tier=ep.tier()==2?dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier.SINGULARITY:
              dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier.PHASE;
        if(ep.kind==Kind.LOGISTICAL_TRANSPORTER)return ep.remainingItems();
        long max=switch(ep.kind) {
            case PRESSURIZED_TUBE -> tier.chemicalPull.get();
            case MECHANICAL_PIPE -> tier.fluidPull.get();
            case UNIVERSAL_CABLE -> tier.energy.get();
            default -> 0L;
        };
        end.state().budget(ep.host.getLevel(),null);
        return Math.max(0,max-end.state().used[end.side().ordinal()]);
    }

    static long wirelessInsert(End end,Object handler,Shipment batch,boolean simulate) {
        var level=end.host().getLevel();
        var pos=end.destination();
        if (!level.shouldTickBlocksAt(pos)) return 0;
        if (end.factory()==null && batch.sample() instanceof ItemStack stack && end.tile().getTransmitter() instanceof LogisticalTransporterBase out
              && !TransporterUtils.canInsert(level,pos,level.getBlockEntity(pos),out.getColor(),stack,end.side(),false)) return 0;
        return PipeIO.insert(handler,batch,simulate);
    }

    private static long deliver(TileEntityTransmitter tile, End end, Object handler, Shipment batch, boolean simulate) {
        if (!end.valid(tile) || batch.amount() <= 0) return 0;
        if (end.state().config.wireless) return wirelessInsert(end,handler,batch,simulate);
        if (batch.sample() instanceof ItemStack item) {
            return ItemTransit.send(tile,batch.face(),end.tile(),end.side(),item.copyWithCount((int)batch.amount()),simulate);
        }
        // Local splitters feed isolated branches directly. Across a trunk, respect its existing
        // medium and never accept two different media in the same server tick.
        if (tile == end.tile() || batch.sample() instanceof Long) return PipeIO.insert(handler,batch,simulate);
        var net = tile.getTransmitter().getTransmitterNetwork();
        if (net instanceof FluidNetwork fluids) {
            var content = fluids.fluidTank.getFluid();
            if (!content.isEmpty() && !batch.same(content)) return 0;
        } else if (net instanceof ChemicalNetwork gas) {
            var content = gas.chemicalTank.getStack();
            if (!content.isEmpty() && !batch.same(content)) return 0;
        } else return 0;
        long now = tile.getLevel().getGameTime();
        var medium = MEDIA.get(net);
        boolean active = medium != null && medium.tick == now;
        if (active && !batch.same(medium.sample.sample())) return 0;
        long accepted = PipeIO.insert(handler,batch,simulate);
        if (!simulate && accepted>0 && !active) MEDIA.put(net,new Medium(now,batch.copy(1)));
        return accepted;
    }

    private static boolean selects(String key, End end) {
        return selects(key,end.id(),end.port().group);
    }

    static boolean selects(String key,String id,String group) {
        return key.equals(id) || key.startsWith("@") && key.length()>1 && group.length()==key.length()-1
              && key.startsWith(group,1);
    }

    private static boolean usable(TileEntityTransmitter tile, net.minecraft.core.BlockPos source, End end) {
        return end.valid(tile) && (tile.getLevel()!=end.host().getLevel() || !source.equals(end.destination()));
    }

    private static Choice candidate(TileEntityTransmitter tile, PipeState s, Shipment batch, int index,
          Rule rule, End end, int weight, int pos, boolean trial) {
        if (!end.valid(tile)) return null;
        var out = end.tile();
        var location = end.destination();
        if (tile.getLevel()==end.host().getLevel() && location.equals(tile.getBlockPos().relative(batch.face()))) return null;
        long budget = Math.min(batch.amount(),remaining(end));
        if (budget == 0) return null;
        var handler = end.handler(PipelineRouting.kind(tile));
        if (handler == null) return null;
        long needed = 0;
        if (rule.strategy == 3) {
            String key = index+"/"+end.id();
            long current = PipeIO.stored(s,handler,batch);
            if (out!=null && batch.sample() instanceof ItemStack item) current += Math.min(Long.MAX_VALUE-current,ItemTransit.incoming(out,end.side(),item));
            if (current >= rule.max) {
                if (!trial && s.filling.remove(key)) tile.setChanged();
                return null;
            }
            if (current >= rule.min && !s.filling.contains(key)) return null;
            needed = rule.max-current;
            budget = Math.min(budget,needed);
        }
        long available = deliver(tile,end,handler,batch.with(budget),true);
        if (available <= 0) return null;
        var level = end.host().getLevel();
        double score = switch (rule.strategy) {
            case 4 -> PipeIO.fullness(s,handler);
            case 5 -> level==tile.getLevel() ? location.distSqr(tile.getBlockPos()) : Double.POSITIVE_INFINITY;
            case 6 -> Attribute.isActive(level.getBlockState(location)) ? 1 : 0;
            default -> -end.port().priority;
        };
        return new Choice(end,handler,weight,pos,score,available,needed);
    }

    record Option(End end, int weight) {}
    static final class Selection {
        final List<Option> options, overflow;
        private long tick=Long.MIN_VALUE;
        private int exhausted;
        private int nextItem;
        private long neighborVersion;
        private List<Shipment> refusals;

        Selection(List<Option> options,List<Option> overflow) {
            this.options=options;
            this.overflow=overflow;
        }

        void begin(long now,long version) {
            if (tick!=now || neighborVersion!=version) {
                if (refusals!=null) refusals.clear();
                if (tick!=now) exhausted=0;
                tick=now;
                neighborVersion=version;
            }
        }

        boolean rejected(Shipment batch) {
            if (refusals!=null) for (var denied:refusals)
                if (denied.amount()==batch.amount() && denied.same(batch.sample())) return true;
            return false;
        }

        // Never share a source-specific self-exclusion, a pulse gate, or a stale positive.
        void reject(TileEntityTransmitter tile,Shipment batch) {
            var source=tile.getBlockPos().relative(batch.face());
            for (var option:options) {
                var end=option.end;
                if (end.port().redstone!=0 || !usable(tile,source,end)) return;
            }
            if (refusals==null) refusals=new ArrayList<>(4);
            if (refusals.size()<8) refusals.add(batch.copy(batch.amount()));
        }
    }

    static Selection automatic(List<End> all) {
        return group(all,false);
    }

    static Selection group(List<End> all,boolean priority) {
        var entries=new ArrayList<Option>(all.size());
        for (var end:all) entries.add(new Option(end,1));
        if (priority) entries.sort(Comparator.comparingInt(o -> -o.end.port().priority));
        return new Selection(entries,List.of());
    }

    private static Selection resolve(TileEntityTransmitter tile, Rule rule, List<End> all) {
        var entries = new ArrayList<Option>();
        var overflow = new ArrayList<Option>();
        if (rule==AUTO) return automatic(all);
        var seen = new HashSet<String>();
        for (int i=0;i<rule.targets.size();i++) {
            String key = rule.targets.get(i);
            int weight = i < rule.weights.size() ? rule.weights.get(i) : 1;
            for (var end : all) {
                if (selects(key,end) && seen.add(end.id())) entries.add(new Option(end,weight));
            }
        }
        if (!rule.overflow.isEmpty()) {
            for (var end : all) {
                if (selects(rule.overflow,end) && seen.add(end.id())) overflow.add(new Option(end,1));
            }
        }
        if (rule.strategy==0 || rule.strategy==3) {
            entries.sort(Comparator.comparingInt(o -> -o.end.port().priority));
        } else if (rule.strategy==5) {
            entries.sort(Comparator.comparingDouble(o -> o.end.host().getLevel()==tile.getLevel() ? o.end.destination().distSqr(tile.getBlockPos()) : Double.POSITIVE_INFINITY));
        }
        return new Selection(entries,overflow);
    }

    private static Plan plan(TileEntityTransmitter tile, PipeState s, PipeConfig cfg, Shipment batch, int index,
          boolean allowBuffer, boolean trial) {
        var rule = ruleAt(cfg,index);
        var all = PipelineRouting.targets(tile,s);
        // Only cache applied rules. A preview may refer to an unsaved, short-lived draft.
        var selected = cfg==s.config ? s.selections.computeIfAbsent(rule,k -> resolve(tile,k,all)) : resolve(tile,rule,all);
        var choices = new ArrayList<Choice>();
        int count = selected.options.size();
        int first = rule.strategy==1 && count>0 ? Math.floorMod(s.cursors[index],count) : 0;
        // Inputs start with cursor zero on a fresh channel. Skip a prefix only
        // when the corresponding faces have spent their entire budget this tick.
        int skip=0;
        boolean grouped = cfg.wireless && s.channel!=null && rule.strategy<=1 && count>=16
              && selected.overflow.isEmpty() && cfg==s.config && !s.output
              && cfg.ports[batch.face().ordinal()].redstone==0;
        if (grouped) {
            selected.begin(tile.getLevel().getServer().getTickCount(),s.channel.neighborVersion);
            if (selected.rejected(batch)) {
                var source=tile.getBlockPos().relative(batch.face());
                boolean known=selected.options.stream().anyMatch(o -> usable(tile,source,o.end));
                return blocked(s,cfg,batch,index,rule,allowBuffer,trial,known);
            }
            skip=selected.exhausted;
            // High-capacity faces often still have budget after a small delivery. Spread the
            // next round-robin sender over the group instead of retrying the same full barrel.
            if (rule.strategy==1 && batch.sample() instanceof ItemStack) first=selected.nextItem;
            first=Math.max(first,skip);
        }
        // Unfiltered fluid channels should keep a second empty branch available for another medium.
        // Probe only compatible destinations, keeping one fallback. Explicit strategies are unchanged.
        boolean classify=rule==AUTO && batch.sample() instanceof net.neoforged.neoforge.fluids.FluidStack;
        int remaining=count-skip;
        for (int i=0;i<remaining;i++) {
            int pos = skip+(first-skip+i)%remaining;
            var entry = selected.options.get(pos);
            if (grouped && pos==selected.exhausted && entry.end.port().redstone==0
                  && entry.end.valid(tile) && remaining(entry.end)==0) {
                selected.exhausted++;
                continue;
            }
            var c = candidate(tile,s,batch,index,rule,entry.end,entry.weight,pos,trial);
            if (c == null) continue;
            if (classify) {
                if (PipeIO.stored(s,c.handler,batch)>0) {
                    choices.clear();
                    choices.add(c);
                    break;
                }
                if (choices.isEmpty()) choices.add(c);
                continue;
            }
            choices.add(c);
            // Priorities, round-robin and distance are preordered. Avoid predicting inventories
            // and pathfinding for the rest of a group once a valid destination has been found.
            if (rule.strategy!=2 && rule.strategy!=4 && rule.strategy!=6) break;
            if ((rule.strategy==4 || rule.strategy==6) && c.score==0) break;
        }
        if (choices.isEmpty()) {
            for (var entry : selected.overflow) {
                var c = candidate(tile,s,batch,index,rule,entry.end,1,-1,trial);
                if (c!=null) {
                    choices.add(c);
                    break;
                }
            }
        }
        if (choices.isEmpty()) {
            var source = tile.getBlockPos().relative(batch.face());
            boolean known = selected.options.stream().anyMatch(o -> usable(tile,source,o.end))
                  || selected.overflow.stream().anyMatch(o -> usable(tile,source,o.end));
            if (grouped && known) selected.reject(tile,batch);
            return blocked(s,cfg,batch,index,rule,allowBuffer,trial,known);
        }
        if (rule.strategy==2) return proportional(s,index,batch.amount(),choices);
        var best = choices.getFirst();
        for (var c : choices) if (c.score<best.score) best=c;
        return new Plan(index,List.of(new Step(best,best.available)),best.available,false);
    }

    private static Plan blocked(PipeState s,PipeConfig cfg,Shipment batch,int index,Rule rule,
          boolean allowBuffer,boolean trial,boolean known) {
        boolean stage = known && allowBuffer && rule.strategy != 3 && s.pending.size()<cfg.buffer;
        if (!trial) s.status = stage ? "staged" : known ? "blocked" : "missing";
        return new Plan(index,List.of(),stage ? batch.amount() : 0,stage);
    }

    // Whole units first, then use a persistent weighted cursor for indivisible remainders.
    private static Plan proportional(PipeState state,int index,long total,List<Choice> candidates) {
        long sum = 0;
        int weights = 0;
        for (var c : candidates) weights += c.weight;
        var steps = new ArrayList<Step>();
        int cursor = Math.floorMod(state.cursors[index],weights);
        int offset = 0;
        for (var c : candidates) {
            long quota = total/weights*c.weight;
            int extra = (int)(total%weights);
            quota += Math.max(0,Math.min(offset+c.weight,cursor+extra)-Math.max(cursor,offset));
            quota += Math.max(0,Math.min(offset+c.weight,cursor+extra-weights)-offset);
            offset += c.weight;
            long n = Math.min(quota,c.available);
            if (n>0) {
                steps.add(new Step(c,n));
                sum+=n;
            }
        }
        return new Plan(index,steps,sum,false);
    }

    private static long execute(TileEntityTransmitter tile, PipeState s, Shipment batch, Plan plan) {
        long sent = 0;
        if (!plan.buffer) {
            var rule = ruleAt(s.config,plan.index);
            for (var step : plan.steps) {
                var c = step.choice;
                var end = c.end;
                int out = end.side().ordinal();
                long amount = Math.min(step.amount,Math.min(batch.amount()-sent,remaining(end)));
                if (amount<=0) continue;
                long actual = deliver(tile,end,c.handler,batch.with(amount),false);
                if (actual == 0) continue;
                sent += actual;
                end.state().count(out,actual,!s.config.wireless);
                if (s.config.wireless) {
                    int tick=tile.getLevel().getServer().getTickCount();
                    s.countWireless(tick,actual);
                    if (s.channel != null) s.channel.delivered(tile.getLevel().getServer(), tick);
                    end.state().countWireless(tick,actual);
                } else if (end.state()!=s) s.total += Math.min(Long.MAX_VALUE-s.total,actual);
                s.lastResource = end.state().lastResource = batch.id();
                s.lastTarget = end.state().lastTarget = end.port().name;
                s.lastFace = end.state().lastFace = end.side();
                end.state().status="flow";
                if (rule.strategy==1 && c.position>=0) {
                    // Revisit the receiving tank first for continuous fluid streams.
                    boolean fluid=rule==AUTO && batch.sample() instanceof net.neoforged.neoforge.fluids.FluidStack;
                    s.cursors[plan.index]=fluid?c.position:c.position+1;
                    if (s.config.wireless && batch.sample() instanceof ItemStack) {
                        var selection=s.selections.get(rule);
                        if(selection!=null && selection.options.size()>=16)
                            selection.nextItem=(c.position+1)%selection.options.size();
                    }
                }
                if (rule.strategy==3) {
                    String key = plan.index+"/"+end.id();
                    if (actual>=c.needed) s.filling.remove(key);
                    else if (s.filling.size()<4096) s.filling.add(key);
                }
            }
            if (rule.strategy == 2 && sent>0) {
                s.cursors[plan.index]=(int)((s.cursors[plan.index]+sent%Integer.MAX_VALUE)%Integer.MAX_VALUE);
            }
            if (sent>0) {
                s.status = "flow";
                tile.setChanged();
            }
        }
        return sent;
    }

    static long receive(TileEntityTransmitter tile, PipeState s, Shipment incoming, boolean simulate) {
        if (s.busy || incoming.amount()<=0 || tile.getTransmitter().isRedstoneActivated()) return 0;
        int side = incoming.face().ordinal();
        long n = Math.min(incoming.amount(),allowance(tile,s,side));
        if (!s.config.wireless && incoming.sample() instanceof ItemStack stack) n=Math.min(n,stack.getMaxStackSize());
        if (n<=0) return 0;
        s.busy=true;
        try {
            var batch = incoming.with(n);
            int rule = match(tile,s.config,batch);
            if (rule<0) {
                if (!simulate) s.status="unmatched";
                return 0;
            }
            var plan = plan(tile,s,s.config,batch,rule,true,simulate);
            if (simulate || plan.amount<=0) return plan.amount;
            long accepted = execute(tile,s,batch,plan);
            if (plan.buffer) {
                s.status="staged";
                s.pending.add(batch.copy(plan.amount));
                tile.setChanged();
                accepted = plan.amount;
            }
            if (accepted>0) s.count(side,accepted,false);
            return accepted;
        } finally {
            s.busy=false;
        }
    }

    private static boolean pull(TileEntityTransmitter tile, PipeState s, Direction face, long budget) {
        var source = PipeIO.handler(tile,face,PipelineRouting.kind(tile));
        int slots = PipeIO.slots(source);
        int side = face.ordinal();
        s.status="empty";
        // Bound the work even on very large drawers. Resume at the next slot on subsequent attempts.
        Shipment blocked = null;
        int start = Math.floorMod(s.nextSlot[side],Math.max(1,slots));
        for (int n=0; n<Math.min(64,slots); n++) {
            int slot = (start+n)%slots;
            s.nextSlot[side] = (slot+1)%slots;
            var sample = Shipment.of(face,PipeIO.stack(source,slot));
            if (sample.amount()<=0 || blocked!=null && blocked.same(sample.sample())) continue;
            int ruleIndex = match(tile,s.config,sample);
            if (ruleIndex<0) {
                s.status="unmatched";
                continue;
            }
            var rule = ruleAt(s.config,ruleIndex);
            long ask = Math.min(budget,sample.amount());
            if (!s.config.wireless && sample.sample() instanceof ItemStack item) ask=Math.min(ask,item.getMaxStackSize());
            long floor = Math.max(rule.keep,sample.sample() instanceof Long ? s.config.reserve : 0);
            if (floor>0) ask=Math.min(ask,PipeIO.stored(s,source,sample)-floor);
            if (ask<=0) {
                s.status="reserved";
                blocked=sample;
                continue;
            }
            var offered = PipeIO.extract(source,slot,sample.with(ask),true);
            if (offered.amount()<=0 || !sample.same(offered.sample())) continue;
            var plan = plan(tile,s,s.config,offered,ruleIndex,true,false);
            if (plan.amount<=0) {
                blocked=sample;
                continue;
            }
            var actual = PipeIO.extract(source,slot,offered.with(plan.amount),false);
            if (actual.amount()<=0) return false;
            long sent = offered.same(actual.sample()) ? execute(tile,s,actual,plan) : 0;
            long remaining = actual.amount()-sent;
            if (remaining>0) {
                // A capability may change its answer between simulation and execution. Restore
                // any rejected quantity; keep an emergency remainder if the source also refuses.
                if (!plan.buffer) remaining-=PipeIO.insert(source,actual.with(remaining),false);
                if (remaining>0) {
                    s.pending.add(actual.copy(remaining));
                    s.status="staged";
                }
            }
            s.count(side,sent+remaining,false);
            tile.setChanged();
            return sent+remaining>0;
        }
        return false;
    }

    static boolean returnPending(TileEntityTransmitter tile, PipeState s) {
        if (s==null || s.busy) return false;
        s.busy = true;
        try {
            for (var it=s.pending.listIterator();it.hasNext();) {
                var batch = it.next();
                var handler = PipeIO.handler(tile,batch.face(),PipelineRouting.kind(tile));
                long n = PipeIO.insert(handler,batch,false);
                if (n>=batch.amount()) it.remove();
                else if (n>0) it.set(batch.with(batch.amount()-n));
            }
            tile.setChanged();
            return s.pending.isEmpty();
        } finally {
            s.busy=false;
        }
    }

    private static boolean drain(TileEntityTransmitter tile, PipeState s) {
        int turn = Math.floorMod(s.pendingTurn++,s.pending.size());
        var batch = s.pending.get(turn);
        int i = batch.face().ordinal();
        int rule = match(tile,s.config,batch);
        long budget = allowance(tile,s,i);
        if (budget<=0 || rule<0 || PipelineRouting.inputId(tile,batch.face())==null) return false;
        var plan = plan(tile,s,s.config,batch.with(Math.min(batch.amount(),budget)),rule,false,false);
        if (plan.amount<=0) return false;
        long sent = execute(tile,s,batch,plan);
        if (sent<=0) return false;
        if (sent==batch.amount()) s.pending.remove(turn);
        else s.pending.set(turn,batch.with(batch.amount()-sent));
        s.count(i,sent,false);
        s.retry[i]=tile.getLevel().getGameTime()+interval(tile);
        tile.setChanged();
        return true;
    }

    private static int interval(TileEntityTransmitter tile) {
        return PipelineRouting.kind(tile)==Kind.LOGISTICAL_TRANSPORTER ? ArmoryPipelines.tier(tile).interval.get() : 1;
    }

    static void tick(TileEntityTransmitter tile, PipeState s) {
        if (s.busy || tile.getTransmitter().isRedstoneActivated()) return;
        var level = tile.getLevel();
        long now = level.getGameTime();
        s.budget(level,tile);
        s.busy=true;
        try {
            if (!s.pending.isEmpty() && now>=s.retryPending) s.retryPending=now+(drain(tile,s)?interval(tile):5);
            if (!s.config.wireless && s.config.rules.isEmpty() || s.pending.size()>=64) return;
            for (var face : PipelineRouting.SIDES) {
                int i=face.ordinal();
                if (s.config.ports[i].mode != 1 || now<s.retry[i]) continue;
                long budget = allowance(tile,s,i);
                if (budget<=0) continue;
                boolean moved;
                s.scanning = true;
                try {
                    moved = pull(tile,s,face,budget);
                    if(moved && s.config.wireless && PipelineRouting.kind(tile)==Kind.LOGISTICAL_TRANSPORTER) {
                        // Ordinary inventories may only give a stack per extraction. Never spend
                        // unbounded time on handlers that return one item or refuse the next pull.
                        for(int pulls=1;pulls<64 && s.pending.isEmpty();pulls++) {
                            long left=allowance(tile,s,i);
                            if(left<=0 || budget-left<64 || !pull(tile,s,face,left))break;
                            budget=left;
                        }
                    }
                } finally {
                    s.scanning = false;
                    s.scans = null;
                }
                if (moved) {
                    s.backoff[i]=0;
                    s.retry[i]=now+(s.config.wireless && PipelineRouting.kind(tile)==Kind.LOGISTICAL_TRANSPORTER?1:interval(tile));
                } else {
                    s.backoff[i]=Math.min(5,s.backoff[i]+1);
                    s.retry[i]=now+(1<<s.backoff[i]);
                }
            }
        } finally {
            s.busy=false;
        }
    }

    static CompoundTag preview(TileEntityTransmitter tile, PipeConfig cfg) {
        var result = new CompoundTag();
        if (tile.getTransmitter() instanceof mekanism.common.content.network.transmitter.ThermodynamicConductor heat) {
            long current = (long)heat.buffer.getTemperature();
            result.putLong("temperature",current);
            result.putString("reason",cfg.temp>0 && (cfg.hot ? current>=cfg.temp : current<cfg.temp) ? "alarm" : "idle");
            return result;
        }
        var state = PipeState.find(tile);
        if (state == null) state = new PipeState();
        if (cfg.wireless!=state.config.wireless || cfg.wireless && !cfg.frequency.equals(state.config.frequency)) {
            result.putString("reason","apply_frequency");
            return result;
        }
        result.putString("reason","empty");
        if (state.busy) return result;
        state.busy = true;
        try {
            for (var face : PipelineRouting.SIDES) {
                int i = face.ordinal();
                if (cfg.ports[i].mode != 1 && cfg.ports[i].mode != 2) continue;
                var handler = PipeIO.handler(tile,face,PipelineRouting.kind(tile));
                for (int j=0;j<Math.min(64,PipeIO.slots(handler));j++) {
                    var batch = Shipment.of(face,PipeIO.stack(handler,j));
                    if (batch.amount()==0) continue;
                    int rule = match(tile,cfg,batch);
                    result.putString("resource",batch.id());
                    if (rule<0) {
                        result.putString("reason","unmatched");
                        continue;
                    }
                    result.putInt("rule",rule+1);
                    long n = Math.min(batch.amount(),allowance(tile,state,i));
                    var setting = ruleAt(cfg,rule);
                    long floor = Math.max(setting.keep,batch.sample() instanceof Long ? cfg.reserve : 0);
                    if (cfg.ports[i].mode==1 && floor>0) n = Math.min(n,Math.max(0,PipeIO.stored(state,handler,batch)-floor));
                    if (cfg.ports[i].limit>0) n = Math.min(n,cfg.ports[i].limit);
                    if (n==0) {
                        result.putString("reason",floor>0?"reserved":"blocked");
                        return result;
                    }
                    var plan = plan(tile,state,cfg,batch.with(n),rule,true,true);
                    var steps = new ListTag();
                    for (var step : plan.steps) {
                        if (steps.size()>=16) break;
                        var end = step.choice.end;
                        var entry = new CompoundTag();
                        entry.putString("name",end.port().name);
                        entry.putString("side",end.side().getName());
                        entry.putLong("amount",step.amount);
                        steps.add(entry);
                    }
                    result.put("steps",steps);
                    result.putString("reason",plan.buffer?"staged":setting.targets.isEmpty() && setting.overflow.isEmpty()?"missing":"blocked");
                    return result;
                }
            }
            return result;
        } finally {
            state.busy=false;
        }
    }
}
