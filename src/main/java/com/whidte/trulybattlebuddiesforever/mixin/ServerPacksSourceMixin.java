package com.whidte.trulybattlebuddiesforever.mixin;

import com.whidte.trulybattlebuddiesforever.registry.BuiltinTraitDatapackGenerator;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.level.validation.DirectoryValidator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;

@Mixin(ServerPacksSource.class)
public abstract class ServerPacksSourceMixin {
    @Inject(
            method = "createPackRepository(Ljava/nio/file/Path;Lnet/minecraft/world/level/validation/DirectoryValidator;)Lnet/minecraft/server/packs/repository/PackRepository;",
            at = @At("HEAD")
    )
    private static void tbbf$generateBuiltinTraitDatapack(Path path, DirectoryValidator validator,
                                                          CallbackInfoReturnable<PackRepository> cir) {
        BuiltinTraitDatapackGenerator.ensureGeneratedIfWorldDatapacksDir(path);
    }
}
