package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.training.PetAttributeModifierApplier;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Helper to resync passive trait modifiers on all loaded pets (e.g. after /reload).
 */
public final class SquadScannerService {
    private SquadScannerService() {}

    public static void resyncAllLoadedPets(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            List<Entity> levelEntities = new ArrayList<>();
            try {
                for (Entity e : level.getAllEntities()) {
                    if (e != null) levelEntities.add(e);
                }
            } catch (ArrayIndexOutOfBoundsException | java.util.ConcurrentModificationException ignored) {
                continue;
            }
            for (Entity e : levelEntities) {
                if (!(e instanceof LivingEntity living)) continue;
                if (!TrulyBestFriendsApi.isTrackedOwnedPet(living, null)) continue;
                PetTraitData data = PetRuntimeCache.readData(living);
                PetTraitData.RuntimeState rt = PetRuntimeCache.get(living.getUUID());
                PetAttributeModifierApplier.syncTraitPassiveModifiers(living, data, rt);
            }
        }
    }
}
