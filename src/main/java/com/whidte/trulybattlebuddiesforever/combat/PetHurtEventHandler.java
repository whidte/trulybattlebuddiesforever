package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.network.NetworkHandler;
import com.whidte.trulybattlebuddiesforever.training.PetAttributeModifierApplier;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import com.whidte.trulybestfriends.network.RecallPetPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Shared incoming-damage pipeline for pets (called by version-specific event listeners).
 * Strict order: reset OOC -> Nine-Linked Rings clamp + Resistance stack (max V)
 * -> absorption shield break cooldown -> hostile-only defensive counter charging.
 */
public final class PetHurtEventHandler {
    private PetHurtEventHandler() {}

    public static void recordWolfArmorAbsorbed(LivingEntity pet, float absorbed) {
        if (pet == null || absorbed <= 0.0f) return;
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        rt.pendingWolfArmorAbsorbed += absorbed;
    }

    public static boolean isFallDamageImmune(LivingEntity pet) {
        if (pet == null || PetStatCapService.isEntityBlacklisted(pet, null)) return false;
        TraitConfig config = TraitConfigManager.get();
        if (!config.movement_speed_percent.immune_fall_damage) return false;
        PetTraitData data = PetRuntimeCache.readData(pet);
        return data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":movement_speed_percent") > 0;
    }

    /**
     * Returns true if {@code target} is a fall-immune pet OR is riding a fall-immune pet mount
     * (e.g. Camel/Horse/Donkey/Mule/Llama whose AbstractHorse#causeFallDamage damages passengers directly).
     */
    public static boolean isFallProtected(LivingEntity target) {
        if (target == null) return false;
        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null) && isFallDamageImmune(target)) {
            return true;
        }
        Entity vehicle = target.getVehicle();
        while (vehicle != null) {
            if (vehicle instanceof LivingEntity mount
                    && TrulyBestFriendsApi.isTrackedOwnedPet(mount, null)
                    && isFallDamageImmune(mount)) {
                return true;
            }
            vehicle = vehicle.getVehicle();
        }
        return false;
    }

    /**
     * Triggers "Thou Shalt Not Die" (请君勿死) on lethal damage:
     * cancels death, sets health to survive_health (default 1.0), clears fire/freeze/harmful effects,
     * consumes 1 charge, and recalls the pet via TBF's snapshot recall.
     * Ignores the 6-pet squad cap; only /kill (GENERIC_KILL) bypasses it.
     */
    public static boolean tryTriggerThouShaltNotDie(LivingEntity pet, DamageSource source) {
        if (pet == null || pet.isRemoved() || !(pet.level() instanceof ServerLevel level) || level.getServer() == null) {
            return false;
        }
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return false;
        if (source != null && source.is(DamageTypes.GENERIC_KILL)) return false;
        UUID ownerUuid = TrulyBestFriendsApi.getPetOwnerUuid(pet);
        if (ownerUuid == null || !TrulyBestFriendsApi.isTrackedOwnedPet(pet, ownerUuid)) return false;

        PetTraitData data = PetRuntimeCache.readData(pet);
        TraitConfig config = TraitConfigManager.get();
        int tier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":thou_shalt_not_die");
        if (tier <= 0) return false;

        long nowDayTime = level.getServer().overworld().getDayTime();
        TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                config, tier, data.deathSaveCharges, data.deathSaveAccumTicks,
                data.deathSaveLastDayTime, nowDayTime);
        data.deathSaveCharges = upd.charges();
        data.deathSaveAccumTicks = upd.accumTicks();
        data.deathSaveLastDayTime = upd.lastDayTime();

        if (data.deathSaveCharges <= 0) {
            if (upd.changed()) {
                PetRuntimeCache.writeData(pet, data);
            }
            return false;
        }

        int maxCharges = TraitMath.computeDeathSaveMaxCharges(config, tier);
        int prevCharges = data.deathSaveCharges;
        long prevAccum = data.deathSaveAccumTicks;
        long prevLastDay = data.deathSaveLastDayTime;
        long prevSeq = data.mutationSeq;
        data.deathSaveCharges = Math.max(0, data.deathSaveCharges - 1);
        if (data.deathSaveLastDayTime < 0L) {
            data.deathSaveAccumTicks = 0L;
            data.deathSaveLastDayTime = nowDayTime;
        }
        data.mutationSeq++;
        PetRuntimeCache.writeData(pet, data);

        float surviveHp = (float) Math.min(pet.getMaxHealth(), Math.max(1.0, config.thou_shalt_not_die.survive_health));
        pet.setHealth(surviveHp);
        pet.clearFire();
        pet.setTicksFrozen(0);
        pet.fallDistance = 0.0F;
        pet.setDeltaMovement(Vec3.ZERO);

        List<MobEffectInstance> harmful = new ArrayList<>();
        for (MobEffectInstance inst : pet.getActiveEffects()) {
            if (inst.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                harmful.add(inst);
            }
        }
        for (MobEffectInstance inst : harmful) {
            pet.removeEffect(inst.getEffect());
        }

        double px = pet.getX();
        double py = pet.getY() + pet.getBbHeight() * 0.5;
        double pz = pet.getZ();
        Component petName = pet.getDisplayName().copy();

        pet.ejectPassengers();
        pet.stopRiding();

        boolean saved = RecallPetPacket.savePetToDisk(ownerUuid, pet, level);
        if (!saved) {
            data.deathSaveCharges = prevCharges;
            data.deathSaveAccumTicks = prevAccum;
            data.deathSaveLastDayTime = prevLastDay;
            data.mutationSeq = prevSeq;
            PetRuntimeCache.writeData(pet, data);
            return false;
        }
        level.playSound(null, px, py, pz, SoundEvents.TOTEM_USE, SoundSource.NEUTRAL, 0.7f, 1.0f);
        level.playSound(null, px, py, pz, SoundEvents.ENDERMAN_TELEPORT, SoundSource.NEUTRAL, 0.7f, 1.1f);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, px, py, pz, 24, 0.35, 0.45, 0.35, 0.25);
        level.sendParticles(ParticleTypes.PORTAL, px, py, pz, 20, 0.3, 0.4, 0.3, 0.15);
        pet.discard();

        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(ownerUuid);
        if (owner != null) {
            NetworkHandler.sendPetDataToPlayer(owner, pet.getUUID(), data, "");
            owner.sendSystemMessage(Component.translatable(
                    "tbbf.msg.thou_shalt_not_die_triggered",
                    petName, data.deathSaveCharges, maxCharges)
                    .withStyle(ChatFormatting.GOLD));
        }
        return true;
    }

    /**
     * Post-armor, pre-absorption hook. Returns the possibly clamped damage value.
     */
    public static float handlePreAbsorption(LivingEntity pet, DamageSource source, float postArmorDamage) {
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return postArmorDamage;
        PetTraitData data = PetRuntimeCache.readData(pet);
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        TraitConfig config = TraitConfigManager.get();

        rt.ticksSinceLastHurt = 0;
        if (isHostileLivingAttacker(pet, source)) {
            rt.markCombatActivity(pet.level().getGameTime(), data, config);
        }

        float result = CustomTraitEffectEngine.applyPreAbsorptionDamageReduction(pet, data, postArmorDamage);
        int ringTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":nine_linked_rings");
        if (ringTier > 0 && data.currentRings >= 1 && result > 1.0e-5f) {
            double threshold = TraitMath.computeRingThreshold(config, ringTier, pet.getMaxHealth());
            TraitMath.RingHitResult ringRes = TraitMath.applyNineLinkedRingHit(result, data.ringDamageAccum, threshold);
            result = ringRes.finalDamage();
            data.ringDamageAccum = ringRes.newAccumulated();
            if (ringRes.brokeRing()) {
                data.currentRings--;
                data.ringRegenTicks = 0;
                MobEffectInstance existing = pet.getEffect(MobEffects.DAMAGE_RESISTANCE);
                int nextAmp = TraitMath.nextRingResistanceAmplifier(
                        existing != null ? existing.getAmplifier() : -1,
                        existing != null,
                        config.nine_linked_rings.max_resistance_level);
                pet.addEffect(new MobEffectInstance(
                        MobEffects.DAMAGE_RESISTANCE,
                        config.nine_linked_rings.resistance_duration_ticks,
                        nextAmp));
                if (pet.level() instanceof ServerLevel sl) {
                    sl.playSound(null, pet.getX(), pet.getY(), pet.getZ(),
                            SoundEvents.SHIELD_BLOCK, SoundSource.NEUTRAL,
                            0.7f, 1.35f + nextAmp * 0.1f);
                    sl.sendParticles(ParticleTypes.ENCHANTED_HIT,
                            pet.getX(), pet.getY() + pet.getBbHeight() * 0.5, pet.getZ(),
                            8, 0.3, 0.3, 0.3, 0.05);
                }
            }
        }

        PetRuntimeCache.writeData(pet, data);

        float effectivePool = pet.getHealth() + pet.getAbsorptionAmount();
        if (result >= effectivePool && tryTriggerThouShaltNotDie(pet, source)) {
            return 0.0f;
        }
        return result;
    }

    /**
     * Post-damage hook. Tracks shield break cooldown and charges auto_defensive_counter.
     */
    public static void handlePostHurt(LivingEntity pet, DamageSource source,
                                      float absBefore, float absAfter, float actualHpLost) {
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return;
        PetTraitData data = PetRuntimeCache.readData(pet);
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        TraitConfig config = TraitConfigManager.get();

        float shieldAbsorbed = Math.max(0.0f, absBefore - absAfter);
        float wolfArmorAbsorbed = rt.pendingWolfArmorAbsorbed;
        rt.pendingWolfArmorAbsorbed = 0.0f;

        int toughTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":armor_to_toughness");
        if (toughTier > 0 && shieldAbsorbed > 1.0e-5f && data.toughnessShieldApplied > 1.0e-4) {
            TraitMath.ToughnessShieldHitResult res = TraitMath.applyToughnessShieldConsumption(
                    data.toughnessShieldApplied, data.toughnessShieldDamageTaken, shieldAbsorbed);
            data.toughnessShieldDamageTaken = res.newDamageTaken();
            if (res.brokeShield()) {
                data.toughnessShieldBreakCooldownTicks =
                        TraitMath.computeToughnessBreakCooldownTicks(config, toughTier);
            }
            PetAttributeModifierApplier.syncToughnessShield(pet, data, rt, res.remainingShield(), false);
        }

        int counterTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":auto_defensive_counter");
        if (counterTier > 0 && !TraitProcDamageUtil.isTraitProc(source) && isHostileLivingAttacker(pet, source)) {
            LivingEntity attacker = (LivingEntity) source.getEntity();
            if (rt.counterState == PetTraitData.CounterState.IDLE) {
                rt.counterState = PetTraitData.CounterState.CHARGING;
                rt.counterTicks = 0;
                rt.accumulatedCharge = 0.0;
                rt.hitCount = 0;
                rt.attackerStack.clear();
            }
            if (rt.counterState == PetTraitData.CounterState.CHARGING) {
                rt.accumulatedCharge += Math.max(0.0f, actualHpLost)
                        + 0.75 * shieldAbsorbed
                        + 0.35 * wolfArmorAbsorbed;
                rt.hitCount++;
                rt.pushAttacker(attacker.getUUID());
            }
        }

        if (!TraitProcDamageUtil.isTraitProc(source) && pet.level() instanceof ServerLevel level) {
            LivingEntity hostileAttacker = isHostileLivingAttacker(pet, source)
                    ? (LivingEntity) source.getEntity() : null;
            CustomTraitEffectEngine.handlePostHurtCustomEffects(
                    pet, hostileAttacker, level, data, rt, Math.max(0.0f, actualHpLost) + shieldAbsorbed);
        }

        PetRuntimeCache.writeData(pet, data);
    }

    private static boolean isHostileLivingAttacker(LivingEntity pet, DamageSource source) {
        if (source == null) return false;
        Entity attacker = source.getEntity();
        if (!(attacker instanceof LivingEntity living)) return false;
        if (living == pet) return false;
        UUID petOwner = TrulyBestFriendsApi.getPetOwnerUuid(pet);
        if (petOwner != null) {
            if (petOwner.equals(living.getUUID())) return false;
            if (TrulyBestFriendsApi.isTrackedOwnedPet(living, petOwner)) return false;
        }
        return true;
    }
}
