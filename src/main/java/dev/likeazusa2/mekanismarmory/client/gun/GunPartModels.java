package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Cache of the seven independently baked rifle part models.
 *
 * <p>Each part is a standalone baked model at a fixed path. The cache is rebuilt exactly once per model bake
 * ({@link net.neoforged.neoforge.client.event.ModelEvent.BakingCompleted}), i.e. after a resource reload has produced a
 * complete new model set; it is never cleared after a bake, so a reload can never leave the renderer without models. A
 * part that is missing from the bake is looked up freshly in the current {@link ModelManager} and is otherwise reported
 * as absent; it is never silently substituted by generated geometry.
 */
public final class GunPartModels {

    /** The seven named parts of the rifle, in render order (stock/grip first, then body, barrel, then attachments). */
    public enum Part {
        STOCK("stock"),
        GRIP("grip"),
        BODY("body"),
        BARREL("barrel"),
        MAGAZINE("magazine"),
        RADIATION_CANISTER("radiation_canister"),
        ACID_CANISTER("acid_canister");

        private final String path;

        Part(String path) {
            this.path = path;
        }

        /** {@return the resource path of this part model, e.g. {@code item/meka_rifle_parts/body}} */
        public String path() {
            return "item/meka_rifle_parts/" + path;
        }

        /** {@return the full resource location of this part model} */
        public ResourceLocation location() {
            return ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, path());
        }

        /** {@return the standalone model key this part is baked under} */
        public ModelResourceLocation modelLocation() {
            return ModelResourceLocation.standalone(location());
        }
    }

    private static final Map<Part, BakedModel> MODELS = new EnumMap<>(Part.class);
    private static final ModelResourceLocation HIGH_CAPACITY_MAGAZINE = ModelResourceLocation.standalone(
          ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, "item/meka_rifle_parts/magazine_high_capacity"));
    @Nullable
    private static BakedModel highCapacityMagazine;

    private GunPartModels() {
    }

    /** Replaces the cache with the freshly baked models; a part that was not baked is left absent. */
    static void rebuild(Map<Part, BakedModel> baked) {
        MODELS.clear();
        MODELS.putAll(baked);
    }

    static void setHighCapacityMagazine(@Nullable BakedModel baked) {
        highCapacityMagazine = baked;
    }

    @Nullable
    public static BakedModel getHighCapacityMagazine() {
        if (highCapacityMagazine != null) return highCapacityMagazine;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getModelManager() == null) return null;
        BakedModel fresh = minecraft.getModelManager().getModel(HIGH_CAPACITY_MAGAZINE);
        return fresh == minecraft.getModelManager().getMissingModel() ? null : fresh;
    }

    static ModelResourceLocation highCapacityMagazineLocation() {
        return HIGH_CAPACITY_MAGAZINE;
    }

    /**
     * {@return the baked model of a part, or {@code null} when the part resource is genuinely absent}.
     *
     * <p>The cache is authoritative after a bake. As a safety net (for example a render before the first bake completed) a
     * cache miss is answered by querying the current {@link ModelManager}; the native missing model is reported as absent
     * rather than as a usable part.
     */
    @Nullable
    public static BakedModel get(Part part) {
        BakedModel cached = MODELS.get(part);
        if (cached != null) {
            return cached;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return null;
        }
        ModelManager modelManager = minecraft.getModelManager();
        if (modelManager == null) {
            return null;
        }
        BakedModel fresh = modelManager.getModel(part.modelLocation());
        if (fresh == null || fresh == modelManager.getMissingModel()) {
            return null;
        }
        return fresh;
    }

    /** {@return whether every part is present in the cache} */
    public static boolean complete() {
        for (Part part : Part.values()) {
            if (!MODELS.containsKey(part)) {
                return false;
            }
        }
        return true;
    }
}
