package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryStructureBuilder;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.LunarArray;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/** No survival recipe: a reusable creative test utility, not a bypass for normal progression. */
public final class MultiblockBuilderItem extends Item {
    private static final String MODE = "armory_builder_structure";
    private static final String TEXT = "tooltip.mekanismarmory.multiblock_builder.";

    public MultiblockBuilderItem(Properties properties) { super(properties.stacksTo(1).rarity(Rarity.EPIC)); }

    /** Lunar uses the condenser's blocks and multiblock manager, but has its own saved builder selection. */
    public enum Mode {
        FUSION(MegastructureKind.FUSION),
        SYNTHESIS(MegastructureKind.SYNTHESIS),
        CONDENSER(MegastructureKind.CONDENSER),
        CORONA(MegastructureKind.CORONA),
        LUNAR(MegastructureKind.CONDENSER),
        CELL("electrolytic", 5, 18),
        TOWER("distillation", 13, 7),
        ROTOR("phase_rotary", 8, 17);

        private final String processing;
        private final int height, depth;

        Mode(String processing, int height, int depth) {
            this.kind = null;
            this.processing = processing;
            this.height = height;
            this.depth = depth;
        }

        private final MegastructureKind kind;

        Mode(MegastructureKind kind) {
            this.kind = kind;
            processing = null;
            height = depth = 0;
        }

        private String id() {
            if (processing != null) return processing;
            return this == LUNAR ? "lunar_array" : kind.id;
        }

        private Component title() {
            if (processing != null) return Component.translatable("block.mekanismarmory." + processing + "_controller");
            return Component.translatable("multiblock.mekanismarmory.name." + id());
        }

        private Component selection() {
            if (processing != null) return Component.translatable(TEXT + "selected", title(), 7, height, depth);
            int diameter = LunarArray.RADIUS * 2 + 1;
            return this == LUNAR ? Component.translatable(TEXT + "selected", title(), diameter, LunarArray.HEIGHT, diameter)
                  : Component.translatable(TEXT + "selected", title(), kind.sizeX, kind.sizeY, kind.sizeZ);
        }

        private Mode effective(Player player) {
            return this == CONDENSER && LunarArray.segment(player.getOffhandItem()) ? LUNAR : this;
        }
    }

    public static Mode selectedMode(ItemStack stack) {
        String id = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(MODE);
        if (id.isEmpty()) return Mode.FUSION;
        for (var mode : Mode.values()) if (mode.id().equals(id)) return mode;
        throw new IllegalArgumentException("Unknown test builder structure: " + id);
    }

    @org.jetbrains.annotations.Nullable
    public static MegastructureKind selected(ItemStack stack) {
        return selectedMode(stack).kind;
    }

    public static void select(ItemStack stack, MegastructureKind kind) {
        select(stack, Mode.valueOf(kind.name()));
    }

    public static void select(ItemStack stack, Mode mode) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(MODE, mode.id()));
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        Level level = context.getLevel();
        if (!player.isCreative() || player.isSpectator()) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable(TEXT + "creative_only"), true);
            return InteractionResult.FAIL;
        }
        ItemStack stack = context.getItemInHand();
        if (player.isShiftKeyDown()) return cycle(level, player, stack);
        if (!level.isClientSide) {
            Mode mode = selectedMode(stack).effective(player);
            var result = mode.processing != null
                  ? ArmoryStructureBuilder.processing((ServerLevel) level, player, CodexPlan.Kind.valueOf(mode.name()),
                        context.getClickedPos().relative(context.getClickedFace()), player.getDirection())
                  : ArmoryStructureBuilder.build((ServerLevel) level, player, mode.kind,
                  context.getClickedPos().relative(context.getClickedFace()), player.getDirection(),
                  mode == Mode.LUNAR);
            player.displayClientMessage(Component.translatable(TEXT + result.message(), mode.title(),
                  result.pos().getX(), result.pos().getY(), result.pos().getZ()), true);
            if (!result.success()) return InteractionResult.FAIL;
            level.playSound(null, result.pos(), ArmorySounds.BUILDER_COMPLETE.get(), SoundSource.BLOCKS, .66F, 1F);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) return InteractionResultHolder.pass(stack);
        InteractionResult result = cycle(level, player, stack);
        return new InteractionResultHolder<>(result, stack);
    }

    private InteractionResult cycle(Level level, Player player, ItemStack stack) {
        if (!player.isCreative() || player.isSpectator()) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable(TEXT + "creative_only"), true);
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            Mode[] modes = Mode.values();
            Mode next = modes[(selectedMode(stack).ordinal() + 1) % modes.length];
            select(stack, next);
            player.displayClientMessage(next.effective(player).selection(), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        Mode mode = selectedMode(stack);
        tooltip.add(mode.selection().copy().withStyle(ChatFormatting.AQUA));
        if (mode == Mode.CONDENSER) tooltip.add(Component.translatable(TEXT + "lunar").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.translatable(TEXT + "controls").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(TEXT + "creative_only").withStyle(ChatFormatting.LIGHT_PURPLE));
    }

    @Override public boolean isFoil(ItemStack stack) { return true; }
}
