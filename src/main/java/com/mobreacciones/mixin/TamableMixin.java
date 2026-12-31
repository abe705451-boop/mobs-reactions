package com.mobreacciones.mixin;

import com.mobreacciones.Mascotas;
import net.minecraft.world.entity.TamableAnimal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Mientras tiene una orden, la mascota no se teletransporta ni sigue al dueño
@Mixin(TamableAnimal.class)
public class TamableMixin {
    @Inject(method = "unableToMoveToOwner", at = @At("HEAD"), cancellable = true, require = 0)
    private void mobreacciones$quieta(CallbackInfoReturnable<Boolean> cir) {
        if (Mascotas.CON_ORDEN.contains(((TamableAnimal) (Object) this).getUUID())) cir.setReturnValue(true);
    }
}
