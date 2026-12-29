package com.whidte.trulybattlebuddiesforever.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PetRuntimeCache {
    private static final Map<UUID, PetTraitData.RuntimeState> STATES = new ConcurrentHashMap<>();

    private PetRuntimeCache() {}

    public static PetTraitData.RuntimeState get(UUID petUuid) {
        return STATES.computeIfAbsent(petUuid, k -> new PetTraitData.RuntimeState());
    }

    public static void clear() {
        STATES.clear();
    }

    public static PetTraitData readData(LivingEntity pet) {
        CompoundTag persistent = pet.getPersistentData();
        return PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
    }

    public static void writeData(LivingEntity pet, PetTraitData data) {
        pet.getPersistentData().put(PetTraitData.ROOT_TAG, data.save());
    }
}
