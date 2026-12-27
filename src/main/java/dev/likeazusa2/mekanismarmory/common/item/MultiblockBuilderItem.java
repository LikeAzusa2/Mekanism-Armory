package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryStructureBuilder;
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

    public static MegastructureKind selected(ItemStack stack) {
        String id = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(MODE);
        if (id.isEmpty()) return MegastructureKind.FUSION;
        for (var kind : MegastructureKind.values()) if (kind.id.equals(id)) return kind;
        throw new IllegalArgumentException("Unknown test builder structure: " + id);
    }

    public static void select(ItemStack stack, MegastructureKind kind) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(MODE, kind.id));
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
            var kind = selected(stack);
            var result = ArmoryStructureBuilder.build((ServerLevel) level, player, kind,
                  context.getClickedPos().relative(context.getClickedFace()), player.getDirection(),
                  LunarArray.segment(player.getOffhandItem()));
            player.displayClientMessage(Component.translatable(TEXT + result.message(), name(kind),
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
            var kinds = MegastructureKind.values();
            var next = kinds[(selected(stack).ordinal() + 1) % kinds.length];
            select(stack, next);
            boolean lunar = next == MegastructureKind.CONDENSER && LunarArray.segment(player.getOffhandItem());
            int diameter = 2 * LunarArray.RADIUS + 1;
            player.displayClientMessage(Component.translatable(TEXT + "selected", name(next), lunar ? diameter : next.sizeX,
                  lunar ? LunarArray.HEIGHT : next.sizeY, lunar ? diameter : next.sizeZ), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static Component name(MegastructureKind kind) { return Component.translatable("multiblock.mekanismarmory.name." + kind.id); }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        var kind = selected(stack);
        tooltip.add(Component.translatable(TEXT + "selected", name(kind), kind.sizeX, kind.sizeY, kind.sizeZ).withStyle(ChatFormatting.AQUA));
        if (kind == MegastructureKind.CONDENSER) tooltip.add(Component.translatable(TEXT + "lunar").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.translatable(TEXT + "controls").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(TEXT + "creative_only").withStyle(ChatFormatting.LIGHT_PURPLE));
    }

    @Override public boolean isFoil(ItemStack stack) { return true; }
}
