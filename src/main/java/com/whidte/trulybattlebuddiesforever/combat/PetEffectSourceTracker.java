package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TraceableEntity;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks which owned pet applied harmful/non-beneficial {@link MobEffect}s to a target,
 * and maintains the active server-side {@code MobEffectInstance.tick} stack so sourceless
 * DoT damage (Poison, Wither, modded status ticks) can credit the applying pet for Lifesteal.
 */
public final class PetEffectSourceTracker {
    private record RecentAttack(UUID petUuid, long gameTime) {}
    private record ActiveEffectTick(UUID targetUuid, MobEffect effect) {}

    private static final Map<UUID, Map<MobEffect, UUID>> TARGET_EFFECT_PET = new ConcurrentHashMap<>();
    private static final Map<UUID, RecentAttack> RECENT_PET_ATTACKS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Deque<ActiveEffectTick>> ACTIVE_TICK =
            ThreadLocal.withInitial(ArrayDeque::new);

    private PetEffectSourceTracker() {}

    public static void recordRecentPetAttack(LivingEntity target, LivingEntity pet) {
        if (target == null || pet == null || target.level().isClientSide()) return;
        RECENT_PET_ATTACKS.put(target.getUUID(), new RecentAttack(pet.getUUID(), target.level().getGameTime()));
    }

    public static void onEffectAdded(LivingEntity target, @Nullable MobEffect effect, @Nullable Entity effectSource) {
        if (target == null || effect == null || target.level().isClientSide()) return;
        if (effect.isBeneficial()) return;

        UUID targetUuid = target.getUUID();
        if (effectSource != null) {
            LivingEntity sourceLiving = resolveLivingSource(effectSource);
            if (sourceLiving != null && sourceLiving != target
                    && TrulyBestFriendsApi.isTrackedOwnedPet(sourceLiving, null)) {
                TARGET_EFFECT_PET
                        .computeIfAbsent(targetUuid, k -> new ConcurrentHashMap<>())
                        .put(effect, sourceLiving.getUUID());
            } else {
                removeEffectEntry(targetUuid, effect);
            }
            return;
        }

        // Fallback when a modded pet calls target.addEffect(instance) without passing source
        RecentAttack recent = RECENT_PET_ATTACKS.get(targetUuid);
        long now = target.level().getGameTime();
        if (recent != null && now - recent.gameTime() <= 2L) {
            if (!recent.petUuid().equals(targetUuid)) {
                TARGET_EFFECT_PET
                        .computeIfAbsent(targetUuid, k -> new ConcurrentHashMap<>())
                        .put(effect, recent.petUuid());
            }
            return;
        }
        LivingEntity lastHurtBy = target.getLastHurtByMob();
        if (lastHurtBy != null && lastHurtBy != target
                && target.tickCount - target.getLastHurtByMobTimestamp() <= 2
                && TrulyBestFriendsApi.isTrackedOwnedPet(lastHurtBy, null)) {
            TARGET_EFFECT_PET
                    .computeIfAbsent(targetUuid, k -> new ConcurrentHashMap<>())
                    .put(effect, lastHurtBy.getUUID());
        }
    }

    public static void onEffectRemoved(LivingEntity target, @Nullable MobEffect effect) {
        if (target == null || effect == null || target.level().isClientSide()) return;
        removeEffectEntry(target.getUUID(), effect);
    }

    public static void onTargetRemovedOrDied(UUID targetUuid) {
        if (targetUuid == null) return;
        TARGET_EFFECT_PET.remove(targetUuid);
        RECENT_PET_ATTACKS.remove(targetUuid);
    }

    public static void pruneStaleRecentAttacks(long nowGameTime) {
        RECENT_PET_ATTACKS.entrySet().removeIf(entry -> {
            long gt = entry.getValue().gameTime();
            return nowGameTime < gt || nowGameTime - gt > 20L;
        });
    }

    public static void pushActiveTick(UUID targetUuid, @Nullable MobEffect effect) {
        if (targetUuid == null || effect == null) return;
        ACTIVE_TICK.get().push(new ActiveEffectTick(targetUuid, effect));
    }

    public static void popActiveTick() {
        Deque<ActiveEffectTick> stack = ACTIVE_TICK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    @Nullable
    public static LivingEntity resolveActiveDotPet(LivingEntity target) {
        if (target == null || !(target.level() instanceof ServerLevel sl) || sl.getServer() == null) {
            return null;
        }
        Deque<ActiveEffectTick> stack = ACTIVE_TICK.get();
        if (stack.isEmpty()) return null;
        ActiveEffectTick top = stack.peek();
        if (top == null || !top.targetUuid().equals(target.getUUID())) return null;

        Map<MobEffect, UUID> map = TARGET_EFFECT_PET.get(target.getUUID());
        if (map == null) return null;
        UUID petUuid = map.get(top.effect());
        if (petUuid == null || petUuid.equals(target.getUUID())) return null;

        LivingEntity pet = TrulyBestFriendsApi.findLoadedPet(sl.getServer(), petUuid);
        if (pet != null && pet != target && pet.isAlive() && !pet.isRemoved()
                && TrulyBestFriendsApi.isTrackedOwnedPet(pet, null)) {
            return pet;
        }
        return null;
    }

    public static void clear() {
        TARGET_EFFECT_PET.clear();
        RECENT_PET_ATTACKS.clear();
        ACTIVE_TICK.remove();
    }

    private static void removeEffectEntry(UUID targetUuid, MobEffect effect) {
        Map<MobEffect, UUID> map = TARGET_EFFECT_PET.get(targetUuid);
        if (map != null) {
            map.remove(effect);
            if (map.isEmpty()) {
                TARGET_EFFECT_PET.remove(targetUuid, map);
            }
        }
    }

    @Nullable
    private static LivingEntity resolveLivingSource(@Nullable Entity entity) {
        if (entity instanceof LivingEntity living) {
            return living;
        }
        if (entity instanceof TraceableEntity traceable && traceable.getOwner() instanceof LivingEntity owner) {
            return owner;
        }
        return null;
    }
}
