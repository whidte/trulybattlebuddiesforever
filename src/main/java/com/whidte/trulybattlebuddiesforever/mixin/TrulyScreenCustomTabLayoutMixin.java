package com.whidte.trulybattlebuddiesforever.mixin;

import com.whidte.trulybestfriends.api.client.TrulySideTabContext;
import com.whidte.trulybestfriends.tab.TrulyScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TrulyScreen.class, remap = false)
public abstract class TrulyScreenCustomTabLayoutMixin {
    @Shadow
    protected int leftPos;

    @Shadow
    private boolean fullscreenMode;

    @Shadow
    private int customTabAreaX;

    @Inject(method = "applySidebarLayoutShift", at = @At("RETURN"), require = 0, remap = false)
    private void tbbf$syncCustomTabAreaAfterSidebarShift(CallbackInfo ci) {
        if (!this.fullscreenMode) {
            this.customTabAreaX = this.leftPos + 7;
        }
    }

    @Inject(method = "buildCustomTabContext", at = @At("HEAD"), require = 0, remap = false)
    private void tbbf$syncCustomTabAreaBeforeContext(CallbackInfoReturnable<TrulySideTabContext> cir) {
        if (!this.fullscreenMode) {
            this.customTabAreaX = this.leftPos + 7;
        }
    }
}
