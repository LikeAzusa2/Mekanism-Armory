package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Scale after vanilla clamping on both initial playback and updates. Leave distance, instance identity and muffling intact. */
@Mixin(SoundEngine.class)
abstract class ArmorySoundVolumeMixin {
    @ModifyExpressionValue(method = {"play", "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F"},
          at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"),
          require = 2)
    private float armory$localVolume(float volume, SoundInstance sound) {
        ResourceLocation id = sound.getLocation();
        volume *= dev.likeazusa2.mekanismarmory.client.horizon.HorizonClient.gain(id);
        return MekanismArmory.MOD_ID.equals(id.getNamespace()) ? volume * ArmoryAudio.gain(id.getPath()) : volume;
    }
}
