package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMenu;
import dev.likeazusa2.mekanismarmory.common.machine.IndustrySupply;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Menu-relative operation. The server alone resolves recipes, slot contents, counts and costs. */
public record IndustryProgramPayload(int menuId, ResourceLocation expected, ResourceLocation target, Action action)
      implements CustomPacketPayload {
    public enum Action { SELECT, CONFIRM, SUPPLY, BULK }

    public static final Type<IndustryProgramPayload> TYPE = new Type<>(MekanismArmory.id("industry_program"));
    public static final StreamCodec<FriendlyByteBuf, IndustryProgramPayload> STREAM_CODEC = StreamCodec.of((buf, payload) -> {
        buf.writeVarInt(payload.menuId);
        buf.writeResourceLocation(payload.expected);
        buf.writeResourceLocation(payload.target);
        buf.writeEnum(payload.action);
    }, buf -> new IndustryProgramPayload(buf.readVarInt(), buf.readResourceLocation(), buf.readResourceLocation(), buf.readEnum(Action.class)));

    @Override public Type<IndustryProgramPayload> type() {
        return TYPE;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof ArmoryIndustryMenu menu) {
                var result = menu.apply(player, payload);
                if (result != IndustrySupply.Result.READY) player.displayClientMessage(Component.translatable(result.key()), true);
            }
        });
    }
}
