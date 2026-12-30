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
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

import java.util.UUID;

/**
 * Per-tick server combat logic for every alive tracked pet.
 * Runs all background cooldowns even when traits are unequipped to prevent switch exploits.
 */
public final class PetCombatTickHandler {
    private PetCombatTickHandler() {}

    public static void tickPet(LivingEntity pet, ServerLevel level) {
        if (pet == null || !pet.isAlive() || pet.isRemoved()) return;
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return;
        PetTraitData data = PetRuntimeCache.readData(pet);
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        TraitConfig config = TraitConfigManager.get();

        if (config.movement_speed_percent.immune_fall_damage
                && data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":movement_speed_percent") > 0) {
            pet.resetFallDistance();
        }

        int oldToughShieldCd = data.toughnessShieldBreakCooldownTicks;
        boolean cdTicked = data.toughnessShieldBreakCooldownTicks > 0
                || data.counterCooldownTicks > 0
                || data.detonationCooldownTicks > 0
                || data.cdrIcdTicks > 0;
        data.tickBackgroundCooldowns();
        boolean dirty = cdTicked;
        rt.ticksSinceLastHurt++;

        long now = level.getGameTime();
        if (rt.combatStartGameTick >= 0L && !data.isInCombat(now, config)) {
            rt.combatStartGameTick = -1L;
            rt.recentDamageSamples.clear();
        }

        if (rt.counterState == PetTraitData.CounterState.COOLDOWN && data.counterCooldownTicks <= 0) {
            rt.counterState = PetTraitData.CounterState.IDLE;
        }

        if (rt.pendingLifestealHeal > 0.0) {
            double heal = rt.pendingLifestealHeal;
            rt.pendingLifestealHeal = 0.0;
            if (pet.isAlive()) {
                pet.heal((float) heal);
            }
        }

        // 1. Persistent Regeneration (absorption_shield, Scheme B: 1 + 1% effectiveHp every 50/35/25t)
        int regenTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":absorption_shield");
        if (regenTier > 0) {
            if (data.lastRegenGameTick < 0L || data.lastRegenGameTick > now) {
                data.lastRegenGameTick = now;
                dirty = true;
            } else {
                TraitMath.OfflineRegenResult regen = TraitMath.computeElapsedRegen(
                        config, regenTier, pet.getMaxHealth(), data.lastRegenGameTick, now);
                if (regen.pulses() > 0L) {
                    if (regen.healAmount() > 1.0e-5 && pet.getHealth() < pet.getMaxHealth()) {
                        pet.heal((float) regen.healAmount());
                    }
                    data.lastRegenGameTick = regen.nextPulseGameTick();
                    dirty = true;
                }
            }
        }

        // 2. Armor to Toughness (armor_to_toughness, uncapped RPG, 1:1 synced with yellow-heart shield)
        int toughTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":armor_to_toughness");
        if (toughTier > 0) {
            double armor = pet.getAttributeValue(Attributes.ARMOR);
            double maxShield = TraitMath.computeArmorToToughness(config, toughTier, armor);
            boolean outOfCombat = data.isOutOfCombatFor(now, rt, config.armor_to_toughness.out_of_combat_refill_seconds);

            // Safety net if external code drained yellow hearts below this trait's granted shield
            float currentAbs = pet.getAbsorptionAmount();
            if (data.toughnessShieldApplied > 1.0e-4 && currentAbs + 0.01f < (float) data.toughnessShieldApplied) {
                double missing = data.toughnessShieldApplied - currentAbs;
                TraitMath.ToughnessShieldHitResult res = TraitMath.applyToughnessShieldConsumption(
                        data.toughnessShieldApplied, data.toughnessShieldDamageTaken, missing);
                data.toughnessShieldDamageTaken = res.newDamageTaken();
                data.toughnessShieldApplied = res.remainingShield();
                if (res.brokeShield() && data.toughnessShieldBreakCooldownTicks <= 0) {
                    data.toughnessShieldBreakCooldownTicks = TraitMath.computeToughnessBreakCooldownTicks(config, toughTier);
                }
                dirty = true;
            }

            // Break cooldown just expired -> restore full shield & toughness
            if (oldToughShieldCd == 1 && data.toughnessShieldBreakCooldownTicks == 0) {
                data.toughnessShieldDamageTaken = 0.0;
                rt.toughnessShieldRegenTicks = 0;
                dirty = true;
            }

            // Out of combat 8s -> immediately refill to full and clear break cooldown
            if (outOfCombat && (data.toughnessShieldBreakCooldownTicks > 0
                    || data.toughnessShieldDamageTaken > 1.0e-5
                    || data.toughnessShieldApplied + 0.01 < maxShield)) {
                data.toughnessShieldBreakCooldownTicks = 0;
                data.toughnessShieldDamageTaken = 0.0;
                rt.toughnessShieldRegenTicks = 0;
                dirty = true;
            }

            TraitMath.ToughnessShieldRegenResult regenRes = TraitMath.tickToughnessShieldRegen(
                    config, maxShield, data.toughnessShieldDamageTaken,
                    data.toughnessShieldBreakCooldownTicks, rt.toughnessShieldRegenTicks);
            rt.toughnessShieldRegenTicks = regenRes.newRegenTicks();
            if (regenRes.regenerated()) {
                data.toughnessShieldDamageTaken = regenRes.newDamageTaken();
                dirty = true;
            }

            double desired = TraitMath.computeActiveToughnessShield(
                    maxShield, data.toughnessShieldDamageTaken, data.toughnessShieldBreakCooldownTicks);

            boolean needsSync = Double.isNaN(rt.lastAppliedToughness)
                    || Math.abs(desired - rt.lastAppliedToughness) > 0.01
                    || Math.abs(desired - data.toughnessShieldApplied) > 0.01
                    || (desired > 0.01 && currentAbs + 0.01f < (float) desired);
            if (needsSync) {
                if (PetAttributeModifierApplier.syncToughnessShield(pet, data, rt, desired, true)) {
                    dirty = true;
                }
            }
        } else {
            rt.toughnessShieldRegenTicks = 0;
        }

        // 3. Nine-Linked Rings (nine_linked_rings) — only regenerates while equipped!
        int ringTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":nine_linked_rings");
        if (ringTier > 0) {
            int oocDelay = (int) Math.round(config.nine_linked_rings.out_of_combat_delay_seconds * 20.0);
            if (data.currentRings < config.nine_linked_rings.max_rings) {
                double regenSec = rt.ticksSinceLastHurt >= oocDelay
                        ? config.nine_linked_rings.out_of_combat_regen_seconds
                        : TraitConfig.pickTier(config.nine_linked_rings.combat_regen_seconds, ringTier);
                int neededTicks = Math.max(1, (int) Math.round(regenSec * 20.0));
                data.ringRegenTicks++;
                if (data.ringRegenTicks >= neededTicks) {
                    data.ringRegenTicks = 0;
                    data.currentRings = Math.min(config.nine_linked_rings.max_rings, data.currentRings + 1);
                }
                dirty = true;
            } else if (data.ringDamageAccum > 0.0 && rt.ticksSinceLastHurt >= oocDelay) {
                data.ringDamageAccum = 0.0;
                dirty = true;
            }
        }

        // 4. Auto Defensive Counter (auto_defensive_counter)
        int counterTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":auto_defensive_counter");
        if (counterTier > 0 && rt.counterState == PetTraitData.CounterState.CHARGING) {
            rt.counterTicks++;
            int chargeTicks = Math.max(1, (int) Math.round(config.auto_defensive_counter.charge_seconds * 20.0));
            if (rt.counterTicks >= chargeTicks) {
                executeCounter(pet, level, data, rt, config, counterTier);
                dirty = true;
            }
        }

        // 5. Thou Shalt Not Die (dayTime charge recovery while equipped)
        int saveTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":thou_shalt_not_die");
        if (saveTier > 0 && level.getServer() != null) {
            long nowDayTime = level.getServer().overworld().getDayTime();
            TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                    config, saveTier, data.deathSaveCharges, data.deathSaveAccumTicks,
                    data.deathSaveLastDayTime, nowDayTime);
            if (upd.changed()) {
                data.deathSaveCharges = upd.charges();
                data.deathSaveAccumTicks = upd.accumTicks();
                data.deathSaveLastDayTime = upd.lastDayTime();
                dirty = true;
            }
        }

        // 6. Datapack custom tick effects (passive_mob_effect, periodic_heal)
        CustomTraitEffectEngine.tickCustomTraits(pet, level, data, rt, config);

        if (dirty) {
            PetRuntimeCache.writeData(pet, data);
        }
    }

    private static void executeCounter(LivingEntity pet, ServerLevel level, PetTraitData data,
                                       PetTraitData.RuntimeState rt, TraitConfig config, int tier) {
        var cfg = config.auto_defensive_counter;
        LivingEntity validTarget = null;
        while (!rt.attackerStack.isEmpty()) {
            UUID candidateId = rt.attackerStack.pollFirst();
            Entity candidate = level.getEntity(candidateId);
            if (candidate instanceof LivingEntity living && living.isAlive() && !living.isRemoved()) {
                validTarget = living;
                break;
            }
        }

        int fullCdTicks = Math.max(1, (int) Math.round(TraitConfig.pickTier(cfg.cooldown_seconds, tier) * 20.0));
        if (validTarget == null) {
            rt.accumulatedCharge = 0.0;
            rt.hitCount = 0;
            rt.attackerStack.clear();
            rt.counterTicks = 0;
            rt.counterState = PetTraitData.CounterState.COOLDOWN;
            data.counterCooldownTicks = (int) Math.round(fullCdTicks * (1.0 - cfg.no_target_refund_ratio));
            return;
        }

        double armor = pet.getAttributeValue(Attributes.ARMOR);
        double toughness = pet.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        double attack = pet.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)
                ? pet.getAttributeValue(Attributes.ATTACK_DAMAGE) : 1.0;
        double dmg = TraitMath.computeCounterDamage(
                config, tier, rt.accumulatedCharge, rt.hitCount, armor, toughness, attack);

        rt.accumulatedCharge = 0.0;
        rt.hitCount = 0;
        rt.attackerStack.clear();
        rt.counterTicks = 0;
        rt.counterState = PetTraitData.CounterState.COOLDOWN;
        data.counterCooldownTicks = fullCdTicks;

        if (dmg > 0.0) {
            TraitProcDamageUtil.dealTraitProcDamage(pet, validTarget, (float) dmg, (float) cfg.armor_ignore_ratio);
            Vec3 from = pet.position().add(0.0, pet.getBbHeight() * 0.6, 0.0);
            Vec3 to = validTarget.position().add(0.0, validTarget.getBbHeight() * 0.5, 0.0);
            NetworkHandler.sendCounterBeam(level, from, to);
        }
    }

    public static void executeDetonation(LivingEntity pet, ServerLevel level, LivingEntity target,
                                         PetTraitData data, TraitConfig config, int tier,
                                         @Nullable Holder<DamageType> dominantType) {
        var cfg = config.short_burst_detonation;
        double attack = pet.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)
                ? pet.getAttributeValue(Attributes.ATTACK_DAMAGE) : 1.0;
        double dmg = TraitMath.computeBurstDamage(config, tier, attack);
        data.detonationCooldownTicks = Math.max(1, (int) Math.round(TraitConfig.pickTier(cfg.cooldown_seconds, tier) * 20.0));

        if (target != null && target.isAlive() && !target.isRemoved() && dmg > 0.0) {
            TraitProcDamageUtil.dealTypedTraitProcDamage(pet, target, (float) dmg, dominantType);
            level.sendParticles(ParticleTypes.CRIT,
                    target.getX(), target.getY() + target.getBbHeight() * 0.5, target.getZ(),
                    10, 0.35, 0.35, 0.35, 0.1);
        }
    }
}
