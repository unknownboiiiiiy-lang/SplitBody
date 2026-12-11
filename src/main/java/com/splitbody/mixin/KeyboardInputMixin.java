package com.splitbody.mixin;

import com.splitbody.client.ClientCompat;
import com.splitbody.client.SplitClient;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * After vanilla has read the real keyboard for this tick: report it (when our keys drive someone
 * else's legs) and replace it with the remote driver's input (when someone else drives our legs).
 * The mixin extends ClientInput only to reach its public keyPresses field.
 */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void splitbody$afterTick(CallbackInfo ci) {
        SplitClient.Raw replacement = SplitClient.process(ClientCompat.read(this.keyPresses));
        if (replacement != null) {
            this.keyPresses = ClientCompat.toInput(replacement);
        }
    }
}
