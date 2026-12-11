package com.splitbody.mixin;

import com.splitbody.client.ClientCompat;
import com.splitbody.client.SplitClient;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps the movement vector in step with the (possibly replaced) key presses. */
@Mixin(ClientInput.class)
public abstract class ClientInputMixin {

    @Inject(method = "getMoveVector", at = @At("RETURN"), cancellable = true)
    private void splitbody$moveVector(CallbackInfoReturnable<Vec2> cir) {
        SplitClient.Raw override = SplitClient.currentOverride();
        if (override != null) {
            cir.setReturnValue(ClientCompat.toMove(override));
        }
    }
}
