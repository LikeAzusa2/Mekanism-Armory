package dev.likeazusa2.mekanismarmory.client.weapon;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.codex.CodexHands;
import dev.likeazusa2.mekanismarmory.client.gun.MekaRifleArmPose;
import dev.likeazusa2.mekanismarmory.client.gun.MekaRifleFirstPersonArms;
import dev.likeazusa2.mekanismarmory.client.pistol.PistolClient;
import dev.likeazusa2.mekanismarmory.client.pistol.PistolHands;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperControls;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperFirstPerson;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperPlayerPose;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.network.GunControlPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Item-specific hooks behind the existing shared native hand/input entry points. Rifle mechanics stay in their original classes. */
public final class WeaponClientDispatch {
    private static final List<Client> CLIENTS = List.of(new Client() {
        @Override public boolean matches(ItemStack stack) { return stack.getItem() instanceof MekaRifleItem; }
        @Override public void renderHand(RenderHandEvent event) { MekaRifleFirstPersonArms.renderRifleHand(event); }
        @Override public void pose(PlayerModel<?> model, AbstractClientPlayer player) { MekaRifleArmPose.posePlayerModel(model,player); }
        @Override public boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                         ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
            return MekaRifleArmPose.drawHeldRifle(model,player,stack,hand,context,pose,buffers,light);
        }
        @Override public void reload() { PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.RELOAD)); }
    }, new Client() {
        @Override public boolean matches(ItemStack stack) { return stack.getItem() instanceof MekaSniperItem; }
        @Override public void tick() { SniperControls.tick(); }
        @Override public void renderHand(RenderHandEvent event) { SniperFirstPerson.renderHand(event); }
        @Override public void pose(PlayerModel<?> model, AbstractClientPlayer player) { SniperPlayerPose.posePlayerModel(model,player); }
        @Override public boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                         ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
            return SniperPlayerPose.drawHeld(model,player,stack,hand,context,pose,buffers,light);
        }
        @Override public void reload() { SniperControls.reload(); }
    }, new Client() {
        @Override public boolean matches(ItemStack stack) { return stack.getItem() instanceof MekaPistolItem; }
        @Override public void tick() { PistolClient.tick(); }
        @Override public void renderHand(RenderHandEvent event) { PistolHands.renderHand(event); }
        @Override public void pose(PlayerModel<?> model, AbstractClientPlayer player) { PistolHands.pose(model, player); }
        @Override public boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                         ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
            return PistolHands.drawHeld(model, player, stack, hand, context, pose, buffers, light);
        }
        @Override public void reload() { PistolClient.reload(-1); }
    });

    private WeaponClientDispatch() { }

    private static Client forStack(ItemStack stack) {
        for (Client client : CLIENTS) if (client.matches(stack)) return client;
        return null;
    }
    public static boolean handlesAttack(ItemStack stack) { return forStack(stack) != null; }
    public static void tick() {
        CLIENTS.forEach(Client::tick);
        WeaponFeedSound.tick();
    }

    public static void reload(Minecraft minecraft) {
        WeaponFeedSound.clear();
        var player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null || !SniperControls.validContext(minecraft,player)) return;
        Client client = forStack(player.getMainHandItem());
        if (client != null) client.reload();
    }

    public static void renderHand(RenderHandEvent event) {
        var player = Minecraft.getInstance().player;
        Client client = player == null ? null : forStack(player.getMainHandItem());
        if (client != null) client.renderHand(event);
    }

    public static void beforePlayerPose(PlayerModel<?> model) {
        ThirdPersonWeaponPose.restoreBody(model);
        SniperPlayerPose.restoreNativeScales(model);
    }
    public static void posePlayerModel(PlayerModel<?> model, AbstractClientPlayer player) {
        if (CodexHands.pose(model, player)) return;
        Client client = forStack(player.getMainHandItem());
        if (client != null) client.pose(model,player);
    }

    public static boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                   ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
        if (CodexHands.drawHeld(model, player, stack, hand, pose, buffers, light)) return true;
        Client client = forStack(player.getMainHandItem());
        return client != null && client.drawHeld(model,player,stack,hand,context,pose,buffers,light);
    }

    private interface Client {
        boolean matches(ItemStack stack);
        default void tick() { }
        void reload();
        void renderHand(RenderHandEvent event);
        void pose(PlayerModel<?> model, AbstractClientPlayer player);
        boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                         ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light);
    }
}
