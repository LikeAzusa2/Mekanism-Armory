package dev.likeazusa2.mekanismarmory.common.codex;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryJob;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryMagazineOperations;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile;
import dev.likeazusa2.mekanismarmory.common.multiblock.HorizonGate;
import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingController;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class CodexEvents {
    private CodexEvents() {}
    private static final List<EquipmentSlot> ARMOR = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);
    private static final Map<ServerPlayer, Integer> NOTIFIED = new WeakHashMap<>();
    private static final Map<ServerPlayer, Session> OPEN = new WeakHashMap<>();
    private static final Map<ServerPlayer, Observation> OBSERVING = new WeakHashMap<>();

    private static final class Observation {
        final BlockPos pos;
        final String node;
        long until;
        boolean built, confirmed;

        Observation(BlockPos pos, String node, long until, boolean built) {
            this.pos = pos;
            this.node = node;
            this.until = until;
            this.built = built;
        }
    }

    private static final class Session {
        final InteractionHand hand;
        int tap = -10, preference = -1, check = -10;
        boolean watching, dirty;
        HorizonGate gate;
        long seen;
        CompoundTag previous, machine;
        BlockPos inspected;
        Session(InteractionHand hand) { this.hand = hand; }
        boolean held(ServerPlayer p) { return p.isAlive() && !p.isRemoved() && p.getItemInHand(hand).getItem() instanceof FieldCodexItem; }
    }

    static void notice(ServerPlayer p, String node) {
        if (p.connection == null || OPEN.containsKey(p) || p.tickCount < NOTIFIED.getOrDefault(p, 0)) return;
        NOTIFIED.put(p, p.tickCount + 60);
        p.displayClientMessage(net.minecraft.network.chat.Component.translatable("codex.mekanismarmory.toast.unlocked",
              net.minecraft.network.chat.Component.translatable("codex.mekanismarmory." + node + ".name")), true);
    }

    private static void changed(ServerPlayer p, boolean changed) {
        if (!changed) return;
        var session = OPEN.get(p);
        if (session != null) session.dirty = true;
    }

    private static String path(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return MekanismArmory.MOD_ID.equals(id.getNamespace()) ? id.getPath() : "";
    }

    public static void open(ServerPlayer p, InteractionHand hand, BlockPos pos) {
        Session session = new Session(hand);
        if (!session.held(p) || p.isSpectator()) return;
        var book = new CodexProgress(p);
        book.initialize(p);
        String target = "", node = "";
        if (pos != null && p.canInteractWithBlock(pos, 0) && p.level().hasChunkAt(pos)) {
            target = path(p.level().getBlockState(pos));
            node = CodexIndex.node(target);
            if (node.equals("ch4_condenser") && p.level().getBlockEntity(pos) instanceof ArmoryMultiblockTile t && t.isLunarArray()) {
                node = "ch4_lunar";
            }
            if (node.startsWith("ch6_") && (book.signal() < 4 || p.level().dimension() != HorizonTransit.LEVEL)) {
                node = target.equals("observation_terminal") && book.signal() == 5 ? "ch6_signal" : "";
            }
            if (!node.isEmpty()) {
                book.discover(node);
                observe(p, pos, node, false);
                if (node.startsWith("ch4_") || processNode(node)) {
                    session.inspected = pos.immutable();
                    sampleMachine(p, session);
                }
            } else target = "";
        }
        session.dirty = false;
        OPEN.put(p, session);
        PacketDistributor.sendToPlayer(p, new CodexPacket.Update("open", node, book.opening(target)));
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(p, new CodexPacket.Pose(p.getId(), true, false));
    }

    static void appendMachine(ServerPlayer player, CompoundTag out) {
        var session = OPEN.get(player);
        if (session != null && session.machine != null) out.put("machine", session.machine.copy());
    }

    private static boolean processNode(String id) {
        return id.equals("ch3_electrolysis") || id.equals("ch3_distill_rotary");
    }

    private static ProcessingController processingOwner(ServerPlayer p, BlockPos pos) {
        var index = ((InteriorUpdates.Access) p.serverLevel()).armory$interiorUpdates();
        ProcessingController owner = index.towerShell(pos);
        if (owner == null) owner = index.cellShell(pos);
        if (owner == null) owner = index.rotorShell(pos);
        return owner;
    }

    private static void sampleMachine(ServerPlayer p, Session session) {
        BlockPos pos = session.inspected;
        var level = p.serverLevel();
        CompoundTag reading = null;
        if (pos.closerToCenterThan(p.position(), 18) && level.hasChunkAt(pos)) {
            String node = CodexIndex.node(path(level.getBlockState(pos)));
            if (level.getBlockEntity(pos) instanceof ArmoryMultiblockTile shell) {
                reading = new CompoundTag();
                var data = shell.getMultiblock();
                reading.putString("node", shell.isLunarArray() ? "ch4_lunar" : node);
                if (data.isFormed()) data.writeDiagnostics(reading);
                else reading.putString("status", "unformed");
            } else if (processNode(node)) {
                reading = new CompoundTag();
                reading.putString("node", node);
                var owner = processingOwner(p, pos);
                if (owner != null) owner.writeDiagnostics(reading);
                else reading.putString("status", "unformed");
            }
        }
        if (reading == null) session.inspected = null;
        if (!java.util.Objects.equals(reading, session.machine)) {
            session.machine = reading;
            session.dirty = true;
        }
    }

    private static void close(ServerPlayer p) {
        if (OPEN.remove(p) != null && !p.isRemoved()) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(p, new CodexPacket.Pose(p.getId(), false, false));
        }
    }

    public static void intent(ServerPlayer p, CodexPacket packet) {
        var session = OPEN.get(p);
        if (session == null) return;
        if (!session.held(p) || packet.action().equals("close")) {
            close(p);
            return;
        }
        switch (packet.action()) {
            case "read" -> changed(p, new CodexProgress(p).read(packet.node()));
            case "browse_on", "browse_off" -> {
                if (session.preference == p.tickCount) return;
                session.preference = p.tickCount;
                changed(p, new CodexProgress(p).browse(packet.action().equals("browse_on")));
            }
            case "click" -> {
                if (p.tickCount - session.tap >= 3) {
                    session.tap = p.tickCount;
                    PacketDistributor.sendToPlayersTrackingEntity(p, new CodexPacket.Pose(p.getId(), true, true));
                }
            }
            case "watch" -> session.watching = true;
            case "unwatch" -> {
                session.watching = false;
                session.gate = null;
                session.previous = null;
            }
        }
    }

    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer p && OPEN.containsKey(p)) {
            PacketDistributor.sendToPlayer(observer, new CodexPacket.Pose(p.getId(), true, false));
        }
    }

    /** Called by existing active arrays. No world scans or chunk requests. */
    public static void nearby(ServerPlayer p, HorizonGate gate) {
        var session = OPEN.get(p);
        if (session != null && session.watching) {
            long now = p.level().getGameTime();
            if (session.gate == null || session.seen != now || p.distanceToSqr(gate.center) < p.distanceToSqr(session.gate.center)) {
                session.gate = gate;
                session.seen = now;
            }
        }
        if (!gate.data.operating() && !gate.open()) return;
        if (p.isSpectator()) return;
        int level = gate.open() ? 3 : 2;
        var progress = p.getData(CodexProgress.DATA);
        boolean full = gate.data.fullLoadPaid();
        if (progress.getInt("signal") >= level && (!full || progress.getBoolean("fullLoad"))) return;
        var book = new CodexProgress(p);
        boolean changed = book.signal(level);
        if (full) changed |= book.fullLoad();
        if (changed) {
            book.discover("ch4_lunar");
            if (gate.open()) book.equipment(p);
            changed(p, true);
        }
    }

    private static void checklist(ServerPlayer p, Session session) {
        var tag = new CompoundTag();
        int[] charge = new int[4];
        for (int i = 0; i < 4; i++) {
            var slot = ARMOR.get(i);
            var piece = p.getItemBySlot(slot);
            var container = piece.getItem() instanceof OmegaArmorItem armor && armor.getType().getSlot() == slot ? OmegaEnergy.energy(piece) : null;
            charge[i] = container == null || container.getMaxEnergy() == 0 ? -1
                  : (int) (100D * container.getEnergy() / container.getMaxEnergy());
        }
        tag.putIntArray("charge", charge);
        var kinds = OmegaModule.Kind.values();
        int[] modules = new int[kinds.length];
        for (var kind : kinds) {
            var module = ArmoryOmegaModules.installed(p, kind);
            if (module != null) modules[kind.ordinal()] = (module.isEnabled() ? 1 : -1) * module.getInstalledCount();
        }
        tag.putIntArray("modules", modules);
        HorizonGate gate = session.gate;
        tag.putInt("parallel", -1);
        if (gate != null && gate.level == p.level() && gate.data.isFormed() && session.seen + 6 >= p.level().getGameTime()
              && p.distanceToSqr(gate.center) <= 324) {
            tag.putInt("parallel", gate.data.lunarParallel);
            tag.putInt("streak", gate.fullTicks());
            tag.putBoolean("stable", gate.open());
            tag.putBoolean("deck", p.onGround() && !p.isPassenger() && !gate.inside(p.getBoundingBox())
                  && gate.data.isMaintenanceDeck(p.blockPosition().below()));
            var eye = p.getEyePosition();
            tag.putBoolean("aiming", p.getLookAngle().dot(gate.center.subtract(eye).normalize()) >= .96
                  && GunCollision.visibleContact(p, eye, gate.center));
        } else session.gate = null;
        if (!tag.equals(session.previous)) {
            session.previous = tag;
            changed(p, new CodexProgress(p).equipment(p));
            PacketDistributor.sendToPlayer(p, new CodexPacket.Update("check", "", tag));
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!OPEN.isEmpty()) {
            for (var iterator = OPEN.entrySet().iterator(); iterator.hasNext();) {
                var entry = iterator.next();
                var p = entry.getKey();
                var s = entry.getValue();
                if (p == null || !s.held(p)) {
                    iterator.remove();
                    if (p != null && !p.isRemoved()) PacketDistributor.sendToPlayersTrackingEntityAndSelf(p,
                          new CodexPacket.Pose(p.getId(), false, false));
                    continue;
                }
                if (s.watching && p.tickCount - s.check >= 5) {
                    s.check = p.tickCount;
                    checklist(p, s);
                }
                if (s.inspected != null && p.tickCount % 10 == 0) sampleMachine(p, s);
                if (s.dirty) {
                    s.dirty = false;
                    PacketDistributor.sendToPlayer(p, new CodexPacket.Update("sync", "", new CodexProgress(p).snapshot()));
                }
            }
        }
        if (!OBSERVING.isEmpty() && event.getServer().getTickCount() % 10 == 0) {
            OBSERVING.entrySet().removeIf(e -> inspect(e.getKey(), e.getValue()));
        }
    }

    public static void verified(ServerPlayer p, String node) {
        changed(p, new CodexProgress(p).verify(node));
    }

    public static void upgraded(ServerPlayer p, boolean storage) {
        changed(p, new CodexProgress(p).manufacture(storage ? "ch3_storage" : "ch3_factories"));
        if (storage) verified(p, "ch3_storage");
    }

    private static void item(ServerPlayer p, ItemStack stack, boolean crafted) {
        String path = CodexIndex.path(stack);
        if (!path.isEmpty()) changed(p, new CodexProgress(p).item(path, crafted));
    }

    @SubscribeEvent public static void craft(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || event.getCrafting().isEmpty()) return;
        // A crafted upgrade proves use of an alloy, not that the player personally infused it.
        var matrix = event.getInventory();
        for (int i = 0; i < matrix.getContainerSize(); i++) {
            String path = CodexIndex.path(matrix.getItem(i));
            if (path.startsWith("alloy_")) verified(p, CodexIndex.node(path));
        }
        item(p, event.getCrafting(), true);
    }

    @SubscribeEvent public static void pickup(ItemEntityPickupEvent.Post event) {
        if (event.getPlayer() instanceof ServerPlayer p) item(p, event.getOriginalStack(), false);
    }

    @SubscribeEvent public static void equipment(LivingEquipmentChangeEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getFrom().getItem() != event.getTo().getItem()) {
            if (event.getSlot().isArmor() && event.getTo().getItem() instanceof OmegaArmorItem) {
                changed(p, new CodexProgress(p).equipment(p));
            } else if (event.getSlot().getType() == EquipmentSlot.Type.HAND) item(p, event.getTo(), false);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            String node = CodexIndex.node(path(event.getPlacedBlock()));
            if (!node.isEmpty() && !node.startsWith("ch6_")) {
                changed(p, new CodexProgress(p).discover(node));
                observe(p, event.getPos(), node, true);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void interact(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer p && !p.isSpectator() && !(event.getItemStack().getItem() instanceof FieldCodexItem)
              && p.level().hasChunkAt(event.getPos())) {
            String node = CodexIndex.node(path(p.level().getBlockState(event.getPos())));
            if (!node.isEmpty() && !node.startsWith("ch6_")) {
                changed(p, new CodexProgress(p).discover(node));
                observe(p, event.getPos(), node, false);
            }
        }
    }

    // Observe only the last device actually inspected or placed. No global machine ticker or force loads.
    private static void observe(ServerPlayer p, BlockPos pos, String node, boolean built) {
        if (!(node.startsWith("ch4_") || node.startsWith("ch3_") || node.equals("ch1_processor") || node.equals("ch1_assembler"))) return;
        var previous = OBSERVING.get(p);
        boolean placed = built || previous != null && previous.built && previous.pos.equals(pos) && previous.node.equals(node);
        boolean part = processNode(node) || node.startsWith("ch4_");
        OBSERVING.put(p, new Observation(pos.immutable(), node, p.level().getGameTime() + (placed && part ? 100 : 2400), placed));
    }

    private static boolean inspect(ServerPlayer p, Observation obs) {
        if (p == null || !p.isAlive() || obs.until < p.level().getGameTime() || !p.level().hasChunkAt(obs.pos)
              || !obs.pos.closerToCenterThan(p.position(), 18)) return true;
        var level = p.serverLevel();
        String node = CodexIndex.node(path(level.getBlockState(obs.pos)));
        var tile = level.getBlockEntity(obs.pos);
        if (tile instanceof dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryInternalTile
              && node.equals("ch4_condenser") && level.hasChunkAt(obs.pos.below())
              && level.getBlockEntity(obs.pos.below()) instanceof ArmoryMultiblockTile support && support.isLunarArray()) {
            tile = support;
        }
        if (tile instanceof ArmoryMultiblockTile shell && shell.isLunarArray()) node = "ch4_lunar";
        if (!node.equals(obs.node) && !(node.equals("ch4_lunar") && obs.node.equals("ch4_condenser"))) return true;
        boolean formed = false, running = false;
        if (tile instanceof ArmoryMultiblockTile shell) {
            var data = shell.getMultiblock();
            formed = data.isFormed();
            running = formed && data.recentOutput(level.getGameTime());
            if (formed && data.lunar && (data.operating() || data.horizonOpen())) {
                var book = new CodexProgress(p);
                changed(p, book.signal(data.horizonOpen() ? 3 : 2));
                if (data.fullLoadPaid()) changed(p, book.fullLoad());
            }
            if (running && node.equals("ch4_condenser")) changed(p, new CodexProgress(p).signal(1));
        } else if (processNode(node)) {
            ProcessingController owner = processingOwner(p, obs.pos);
            formed = owner != null;
            running = formed && owner.recentWork(level.getGameTime());
        } else if (tile instanceof dev.likeazusa2.mekanismarmory.common.pump.IndustrialPump pump) {
            running = pump.usage() > 0 || !pump.throughput().isEmpty();
        } else if (tile instanceof mekanism.common.tile.transmitter.TileEntityTransmitter pipe) {
            var network = pipe.getTransmitter().getTransmitterNetwork();
            running = network != null && network.getTransmitters().size() > 1;
            var state = dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeState.find(pipe);
            if (state != null && state.config.wireless && state.throughput(p.server.getTickCount()) > 0) {
                verified(p, "ch3_wireless");
                running = true;
            }
        } else if (node.equals("ch3_storage")) {
            running = switch (tile) {
                case mekanism.common.tile.TileEntityBin bin -> bin.getBinSlot().getCount() > 0;
                case mekanism.common.tile.TileEntityChemicalTank tank -> !tank.getChemicalTank().isEmpty();
                case mekanism.common.tile.TileEntityFluidTank tank -> tank.fluidTank.getFluidAmount() > 0;
                case mekanism.common.tile.TileEntityEnergyCube cube -> cube.getEnergyContainer().getEnergy() > 0;
                case null, default -> false;
            };
        } else if (node.equals("ch3_factories") && tile instanceof mekanism.common.tile.base.TileEntityMekanism factory) {
            running = factory.getActive();
        }
        if (formed && !obs.confirmed) {
            obs.confirmed = true;
            verified(p, "ch4_multiblock_basics");
        }
        if (formed && obs.built) {
            changed(p, new CodexProgress(p).manufacture(node));
            // Continue to observe the first run, even if charging takes longer than the formation window.
            obs.built = false;
            obs.until = level.getGameTime() + 2400;
        }
        if (running) verified(p, node);
        return running;
    }

    public static void completed(net.minecraft.world.level.block.entity.BlockEntity machine, ArmoryIndustryJob job) {
        if (OBSERVING.isEmpty()) return;
        OBSERVING.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            if (p == null) return true;
            var watched = entry.getValue();
            if (p.level() != machine.getLevel() || !watched.pos.equals(machine.getBlockPos()) || !watched.pos.closerToCenterThan(p.position(), 18)) return false;
            String node = CodexIndex.node(path(machine.getBlockState()));
            if (!node.equals(watched.node)) return true;
            verified(p, node);
            if (node.equals("ch1_assembler") && !job.program().equals(ArmoryMagazineOperations.UNLOAD)) {
                for (var result : job.outputs()) {
                    if (ArmoryMagazineOperations.isMagazine(result)) {
                        changed(p, new CodexProgress(p).manufacture("ch2_ammo_craft"));
                        break;
                    }
                }
            }
            return true;
        });
    }

    private static void clear(ServerPlayer player) {
        close(player);
        NOTIFIED.remove(player);
        OBSERVING.remove(player);
    }

    @SubscribeEvent public static void changedLevel(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            clear(p);
            if (event.getTo() == HorizonTransit.LEVEL) new CodexProgress(p).arrived();
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) clear(p);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) clear(p);
    }
    @SubscribeEvent public static void shutdown(ServerStoppedEvent event) {
        OBSERVING.clear();
        NOTIFIED.clear();
        OPEN.clear();
    }
}
