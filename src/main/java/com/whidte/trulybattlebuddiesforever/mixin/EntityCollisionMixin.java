package com.whidte.trulybattlebuddiesforever.mixin;

import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(Entity.class)
public abstract class EntityCollisionMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void tbbf$disableAllyPetPush(Entity other, CallbackInfo ci) {
        if (other == null || other == (Object) this) return;
        if (!TraitConfigManager.get().system.disable_ally_pet_collision) return;
        Entity self = (Entity) (Object) this;
        if (self.level().isClientSide()) return;
        UUID selfOwner = TrulyBestFriendsApi.getPetOwnerUuid(self);
        if (selfOwner == null) return;
        if (TrulyBestFriendsApi.isTrackedOwnedPet(self, selfOwner)
                && TrulyBestFriendsApi.isTrackedOwnedPet(other, selfOwner)) {
            ci.cancel();
        }
    }
}
