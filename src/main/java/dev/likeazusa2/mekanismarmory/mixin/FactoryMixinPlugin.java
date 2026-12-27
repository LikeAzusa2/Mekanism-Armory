package dev.likeazusa2.mekanismarmory.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Do not resolve optional mixin targets when MoreMachine is absent. */
public final class FactoryMixinPlugin implements IMixinConfigPlugin {
    @Override public List<String> getMixins() {
        return LoadingModList.get().getModFileById("mekmm")==null ? List.of() :
              List.of("MoreLanesMixin","MoreControlMixin","MoreInstantMixin","MoreTankSortingMixin","MorePlantingMixin","MoreUsageMixin");
    }
    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() {return null;}
    @Override public boolean shouldApplyMixin(String target,String mixin) {return true;}
    @Override public void acceptTargets(Set<String> targets,Set<String> otherTargets) {}
    @Override public void preApply(String target,ClassNode node,String mixin,IMixinInfo info) {}
    @Override public void postApply(String target,ClassNode node,String mixin,IMixinInfo info) {}
}
