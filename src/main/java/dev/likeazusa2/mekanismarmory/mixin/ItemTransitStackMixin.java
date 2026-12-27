package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.ItemTransit;
import it.unimi.dsi.fastutil.longs.LongList;
import mekanism.common.content.transporter.TransporterStack;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TransporterStack.class, remap = false)
abstract class ItemTransitStackMixin implements ItemTransit.Carrier {
    @Unique private ItemTransit.Route armory$endpoints;

    @Shadow public boolean initiatedPath;
    @Shadow private void setPath(Level level, LongList path, TransporterStack.Path type, boolean updateFlowing) {
        throw new AssertionError();
    }

    @Override public ItemTransit.Route armory$route() {
        return armory$endpoints;
    }

    @Override public void armory$route(ItemTransit.Route route) {
        armory$endpoints = route;
    }

    @Override public void armory$path(Level level, LongList path) {
        initiatedPath = true;
        // Mek tests index zero for idle routes even if hasPath() is false. The no-neighbor
        // sentinel lets a parked stack wait without ever appearing to have reached its goal.
        if (path.isEmpty()) setPath(level, LongList.of(Long.MAX_VALUE), TransporterStack.Path.NONE, true);
        else setPath(level, path, TransporterStack.Path.DEST, true);
    }

    @Inject(method = "write", at = @At("TAIL"))
    private void armory$save(HolderLookup.Provider registries, CompoundTag tag, CallbackInfo ci) {
        if (armory$endpoints != null) tag.put("mekanismarmory:route", armory$endpoints.save());
    }

    @Inject(method = "read", at = @At("TAIL"))
    private void armory$load(HolderLookup.Provider registries, CompoundTag tag, CallbackInfo ci) {
        if (tag.contains("mekanismarmory:route")) armory$endpoints = ItemTransit.Route.read(tag.getCompound("mekanismarmory:route"));
    }
}
