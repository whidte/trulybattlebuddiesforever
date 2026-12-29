package com.whidte.trulybattlebuddiesforever.mixin;

import com.whidte.trulybattlebuddiesforever.combat.PetEffectSourceTracker;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MobEffectInstance.class)
public abstract class MobEffectTickMixin {
    @Inject(method = "tick(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/Runnable;)Z", at = @At("HEAD"))
    private void tbbf$pushActiveEffectTick(LivingEntity entity, Runnable onExpiration,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && !entity.level().isClientSide()) {
            PetEffectSourceTracker.pushActiveTick(
                    entity.getUUID(), ((MobEffectInstance) (Object) this).getEffect().value());
        }
    }

    @Inject(method = "tick(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/Runnable;)Z", at = @At("RETURN"))
    private void tbbf$popActiveEffectTick(LivingEntity entity, Runnable onExpiration,
                                          CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && !entity.level().isClientSide()) {
            PetEffectSourceTracker.popActiveTick();
        }
    }
}
