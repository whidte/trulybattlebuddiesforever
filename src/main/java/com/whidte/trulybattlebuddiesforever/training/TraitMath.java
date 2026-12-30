package com.whidte.trulybattlebuddiesforever.training;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;

/**
 * Pure, Minecraft-independent math helpers shared by runtime handlers and standalone smoke tests.
 */
public final class TraitMath {
    public static final double EPS = 1.0e-4;

    private TraitMath() {}

    public record TrainingStepResult(boolean allowed, double actualGain, int xpCost, double newTotal, boolean cappedAfter) {}

    public static double effectiveCap(TraitConfig config, TraitConfig.TrainableAttributeConfig attr, double playerHighWater) {
        if ("absolute_ceiling".equalsIgnoreCase(attr.cap_source)) {
            return attr.absolute_ceiling;
        }
        double ratio = config.attribute_training.cap_ratio;
        return Math.max(attr.min_cap_floor, playerHighWater * ratio);
    }

    public static double clampCapToRuntimeMax(double effectiveCap, double runtimeAttrMax) {
        if (Double.isFinite(runtimeAttrMax) && runtimeAttrMax > 0.0) {
            return Math.min(effectiveCap, runtimeAttrMax);
        }
        return effectiveCap;
    }

    public static TrainingStepResult computeTrainingStep(
            TraitConfig config,
            TraitConfig.TrainableAttributeConfig attr,
            double rawBase,
            double trainedBonus,
            int trainedSteps,
            double effectiveCap) {
        double current = rawBase + trainedBonus;
        double remaining = effectiveCap - current;
        double minFraction = config.attribute_training.min_step_fraction;
        if (remaining + EPS < attr.step * minFraction) {
            return new TrainingStepResult(false, 0.0, 0, current, true);
        }
        double actualGain = Math.min(attr.step, remaining);
        int fullXp = attr.fullStepXp(trainedSteps + 1);
        int finalXp = (actualGain + EPS < attr.step)
                ? Math.max(1, (int) Math.round(fullXp * (actualGain / attr.step)))
                : fullXp;
        double newTotal = current + actualGain;
        double remAfter = effectiveCap - newTotal;
        boolean cappedAfter = remAfter + EPS < attr.step * minFraction;
        return new TrainingStepResult(true, actualGain, finalXp, newTotal, cappedAfter);
    }

    public static int computePersistentRegenIntervalTicks(TraitConfig config, int tier) {
        return Math.max(1, TraitConfig.pickTier(config.absorption_shield.pulse_interval_ticks, tier));
    }

    public static double computePersistentRegenPulseAmount(TraitConfig config, double maxHp) {
        double hEff = config.computeEffectiveHp(maxHp);
        double base = Math.max(0.0, config.absorption_shield.flat_amount)
                + hEff * Math.max(0.0, config.absorption_shield.max_health_fraction);
        return Math.max(0.0, base);
    }

    public record OfflineRegenResult(long pulses, double healAmount, long nextPulseGameTick) {}

    public static OfflineRegenResult computeElapsedRegen(
            TraitConfig config, int tier, double maxHp,
            long lastRegenGameTick, long nowGameTick) {
        int interval = computePersistentRegenIntervalTicks(config, tier);
        if (tier <= 0 || nowGameTick < 0L) {
            return new OfflineRegenResult(0L, 0.0, Math.max(0L, nowGameTick));
        }
        if (lastRegenGameTick < 0L || lastRegenGameTick > nowGameTick) {
            return new OfflineRegenResult(0L, 0.0, nowGameTick);
        }
        long elapsed = nowGameTick - lastRegenGameTick;
        long pulses = elapsed / interval;
        if (pulses <= 0L) {
            return new OfflineRegenResult(0L, 0.0, lastRegenGameTick);
        }
        double perPulse = computePersistentRegenPulseAmount(config, maxHp);
        double totalHeal = Math.min(Math.max(0.0, maxHp), pulses * perPulse);
        long advancedAnchor = lastRegenGameTick + pulses * interval;
        return new OfflineRegenResult(pulses, totalHeal, advancedAnchor);
    }

    /** Pure RPG armor -> toughness conversion (no artificial 16/20 cap). */
    public static double computeArmorToToughness(TraitConfig config, int tier, double armor) {
        if (armor <= 0.0) return 0.0;
        return armor * TraitConfig.pickTier(config.armor_to_toughness.ratios, tier);
    }

    public record ToughnessShieldHitResult(double remainingShield, double newDamageTaken, boolean brokeShield) {}

    /**
     * Active toughness / yellow-heart shield value for armor_to_toughness.
     * Returns 0 while on break cooldown or when maxShield <= 0.
     */
    public static double computeActiveToughnessShield(double maxShield, double damageTaken, int breakCooldownTicks) {
        if (breakCooldownTicks > 0 || maxShield <= 1.0e-5) {
            return 0.0;
        }
        return Math.max(0.0, maxShield - Math.max(0.0, damageTaken));
    }

    /**
     * Consumes absorbed damage from the armor_to_toughness yellow-heart pool.
     * Bonus toughness drops 1:1 with consumed granted yellow hearts; reaching 0 breaks the shield.
     */
    public static ToughnessShieldHitResult applyToughnessShieldConsumption(
            double currentTraitShield, double currentDamageTaken, double absorbedDamage) {
        double cur = Math.max(0.0, currentTraitShield);
        double dmg = Math.max(0.0, currentDamageTaken);
        double consumed = Math.min(cur, Math.max(0.0, absorbedDamage));
        if (consumed <= 1.0e-6) {
            return new ToughnessShieldHitResult(cur, dmg, false);
        }
        double remaining = Math.max(0.0, cur - consumed);
        boolean broke = cur > 1.0e-4 && remaining <= 1.0e-4;
        if (broke) {
            remaining = 0.0;
        }
        return new ToughnessShieldHitResult(remaining, dmg + consumed, broke);
    }

    public static int computeToughnessBreakCooldownTicks(TraitConfig config, int tier) {
        double cdSec = TraitConfig.pickTier(config.armor_to_toughness.break_cooldown_seconds, tier);
        return Math.max(1, (int) Math.round(cdSec * 20.0));
    }

    public record ToughnessShieldRegenResult(double newDamageTaken, int newRegenTicks, boolean regenerated) {}

    /**
     * Ticks unbroken periodic regeneration for armor_to_toughness.
     * Only ticks when not on break cooldown, active shield > 0, and damageTaken > 0.
     * Taking non-breaking damage does not reset the timer; breaking, refilling, or active shield reaching 0 resets it.
     */
    public static ToughnessShieldRegenResult tickToughnessShieldRegen(
            TraitConfig config,
            double maxShield,
            double currentDamageTaken,
            int breakCooldownTicks,
            int currentRegenTicks) {
        double dmg = Math.max(0.0, currentDamageTaken);
        double regenAmount = config.armor_to_toughness.regen_amount;
        int interval = Math.max(1, config.armor_to_toughness.regen_interval_ticks);
        double active = computeActiveToughnessShield(maxShield, dmg, breakCooldownTicks);
        if (breakCooldownTicks > 0 || regenAmount <= 1.0e-6 || dmg <= 1.0e-5 || active <= 1.0e-4) {
            return new ToughnessShieldRegenResult(dmg, 0, false);
        }
        int nextTicks = Math.max(0, currentRegenTicks) + 1;
        if (nextTicks < interval) {
            return new ToughnessShieldRegenResult(dmg, nextTicks, false);
        }
        double newDmg = Math.max(0.0, dmg - regenAmount);
        if (newDmg <= 1.0e-5) {
            newDmg = 0.0;
        }
        return new ToughnessShieldRegenResult(newDmg, 0, true);
    }

    public record RingHitResult(float finalDamage, double newAccumulated, boolean brokeRing) {}

    public static double computeRingThreshold(TraitConfig config, int tier, double maxHp) {
        double hEff = config.computeEffectiveHp(maxHp);
        double effTerm = hEff * TraitConfig.pickTier(config.nine_linked_rings.eff_hp_ratios, tier);
        double rawFloor = maxHp * config.nine_linked_rings.raw_hp_floor_ratio;
        return Math.max(1.0, Math.max(effTerm, rawFloor));
    }

    public static RingHitResult applyNineLinkedRingHit(float incomingDamage, double accumulatedDamage, double threshold) {
        if (incomingDamage <= 1.0e-5f || threshold <= 1.0e-5) {
            return new RingHitResult(incomingDamage, Math.max(0.0, accumulatedDamage), false);
        }
        double acc = Math.max(0.0, accumulatedDamage);
        double remainingToBreak = Math.max(0.0, threshold - acc);
        if (incomingDamage + EPS >= remainingToBreak) {
            float clamped = (float) Math.min(incomingDamage, remainingToBreak);
            return new RingHitResult(clamped, 0.0, true);
        }
        return new RingHitResult(incomingDamage, acc + incomingDamage, false);
    }

    public static int nextRingResistanceAmplifier(int existingAmplifier, boolean alreadyHasResistance, int maxLevel) {
        int maxAmp = Math.max(0, maxLevel - 1);
        if (!alreadyHasResistance) return 0;
        return Math.min(maxAmp, existingAmplifier + 1);
    }

    /** Pure RPG defensive counter (no A_counter cap, no vanilla hard cap; optional attack anchor cap). */
    public static double computeCounterDamage(
            TraitConfig config, int tier,
            double accumulatedCharge, int hitCount,
            double armor, double toughness,
            double petAttackDamage) {
        var cfg = config.auto_defensive_counter;
        double aCounter = armor + cfg.toughness_weight * toughness;
        double baseMult = TraitConfig.pickTier(cfg.charge_base_mult, tier);
        double chargeArmor = TraitConfig.pickTier(cfg.charge_armor_scale, tier);
        double hitArmor = TraitConfig.pickTier(cfg.hit_armor_scale, tier);
        double raw = accumulatedCharge * (baseMult + aCounter * chargeArmor)
                + hitCount * aCounter * hitArmor;
        if (!cfg.enable_attack_anchor_cap) {
            return raw;
        }
        double cap = petAttackDamage * TraitConfig.pickTier(cfg.attack_anchor_multipliers, tier);
        return Math.min(raw, Math.max(0.0, cap));
    }

    public static double computeBurstDamage(TraitConfig config, int tier, double totalAttackDamage) {
        return Math.max(0.0, totalAttackDamage)
                * TraitConfig.pickTier(config.short_burst_detonation.burst_ratios, tier);
    }

    /** Vanilla armor mitigation formula (CombatRules.getDamageAfterAbsorb). */
    public static float afterArmorReduction(float damage, float armor, float toughness) {
        float f = 2.0F + toughness / 4.0F;
        // Support uncapped toughness/armor gracefully while matching vanilla for <=20
        float effectiveArmor = Math.max(0.0F, Math.min(20.0F, Math.max(armor / 5.0F, armor - damage / f)));
        return damage * (1.0F - effectiveArmor / 25.0F);
    }

    public static float computeOverflowArmorPenDamage(
            TraitConfig config, int tier,
            float incomingDamage, float targetArmor, float targetToughness) {
        var cfg = config.overflow_armor_penetration;
        double pen = TraitConfig.pickTier(cfg.pen_ratios, tier);
        float dmg = incomingDamage;
        if (targetArmor < cfg.low_armor_threshold) {
            double overflow = 1.0 - (Math.max(0.0, targetArmor) / cfg.low_armor_threshold);
            double mult = 1.0 + pen * overflow * TraitConfig.pickTier(cfg.overflow_bonus_mult, tier);
            dmg = (float) (dmg * mult);
        }
        float normalAfter = afterArmorReduction(dmg, targetArmor, targetToughness);
        float effArmor = (float) (targetArmor * (1.0 - pen));
        float penAfter = afterArmorReduction(dmg, effArmor, targetToughness);
        if (normalAfter > 1.0e-4f && penAfter > normalAfter) {
            dmg = dmg * (penAfter / normalAfter);
        }
        return dmg;
    }

    /** Uncapped lifesteal using valid hit damage min(dealtDmg, targetPreHitHp). */
    public static double computeLifestealHeal(
            TraitConfig config, int tier,
            double dealtDmg, double targetPreHitHp,
            boolean isTraitProc) {
        double valid = Math.max(0.0, Math.min(dealtDmg, targetPreHitHp));
        double efficiency = isTraitProc ? config.lifesteal.trait_proc_efficiency : 1.0;
        return valid * TraitConfig.pickTier(config.lifesteal.ratios, tier) * efficiency;
    }

    public static double computeEffectiveSpeedPercent(
            TraitConfig config, int tier, double preTraitSpeed) {
        var cfg = config.movement_speed_percent;
        double rawMult = Math.min(cfg.same_source_hard_cap, TraitConfig.pickTier(cfg.tiers, tier));
        if (preTraitSpeed <= 0.0) return 0.0;
        double projected = preTraitSpeed * (1.0 + rawMult);
        if (projected > cfg.final_speed_soft_cap) {
            return Math.max(0.0, (cfg.final_speed_soft_cap / preTraitSpeed) - 1.0);
        }
        return rawMult;
    }

    public static double computeEffectiveFlyingSpeedPercent(TraitConfig config, int tier) {
        if (tier <= 0) return 0.0;
        var cfg = config.movement_speed_percent;
        return Math.max(0.0, Math.min(cfg.same_source_hard_cap, TraitConfig.pickTier(cfg.tiers, tier)));
    }

    public static double computeStepHeightBonus(TraitConfig config, int tier) {
        if (tier <= 0) return 0.0;
        return Math.max(0.0, TraitConfig.pickTier(config.movement_speed_percent.step_height_bonus, tier));
    }

    public static double computeEffectiveFollowRangeBonus(
            TraitConfig config, int tier, double baseFollowRange) {
        var cfg = config.follow_range_bonus;
        double flat = TraitConfig.pickTier(cfg.flat_blocks, tier);
        return Math.max(0.0, Math.min(flat, cfg.final_hard_cap - baseFollowRange));
    }

    public static int computeDeathSaveMaxCharges(TraitConfig config, int tier) {
        if (tier <= 0) return 0;
        return Math.max(0, TraitConfig.pickTier(config.thou_shalt_not_die.max_charges, tier));
    }

    public static long computeDeathSaveCooldownTicks(TraitConfig config) {
        return Math.max(1L, config.thou_shalt_not_die.charge_cooldown_ticks);
    }

    public record DeathSaveChargeUpdate(int charges, long accumTicks, long lastDayTime, boolean changed) {}

    public static DeathSaveChargeUpdate computeDeathSaveChargeUpdate(
            TraitConfig config, int tier, int charges, long accumTicks, long lastDayTime, long nowDayTime) {
        int maxCharges = computeDeathSaveMaxCharges(config, tier);
        long cd = computeDeathSaveCooldownTicks(config);
        if (tier <= 0 || maxCharges <= 0) {
            return new DeathSaveChargeUpdate(charges, accumTicks, lastDayTime, false);
        }
        int cur = charges < 0 ? maxCharges : Math.min(charges, maxCharges);
        long accum = Math.max(0L, Math.min(accumTicks, cd - 1L));
        if (cur >= maxCharges) {
            boolean changed = charges != maxCharges || accumTicks != 0L || lastDayTime != -1L;
            return new DeathSaveChargeUpdate(maxCharges, 0L, -1L, changed);
        }
        if (lastDayTime < 0L || nowDayTime < lastDayTime) {
            return new DeathSaveChargeUpdate(cur, accum, nowDayTime, true);
        }
        long elapsed = nowDayTime - lastDayTime;
        long total = accum + elapsed;
        if (total < cd) {
            boolean changed = charges != cur || accumTicks != accum;
            return new DeathSaveChargeUpdate(cur, accum, lastDayTime, changed);
        }
        long gained = total / cd;
        int nextCharges = (int) Math.min(maxCharges, cur + gained);
        if (nextCharges >= maxCharges) {
            return new DeathSaveChargeUpdate(maxCharges, 0L, -1L, true);
        }
        return new DeathSaveChargeUpdate(nextCharges, total % cd, nowDayTime, true);
    }

    public static long computeDeathSaveRemainingTicks(
            TraitConfig config, int tier, int charges, long accumTicks, long lastDayTime,
            long nowDayTime, boolean equipped) {
        int maxCharges = computeDeathSaveMaxCharges(config, tier);
        if (tier <= 0 || maxCharges <= 0) return 0L;
        long cd = computeDeathSaveCooldownTicks(config);
        int cur = charges < 0 ? maxCharges : Math.min(charges, maxCharges);
        if (cur >= maxCharges) return 0L;
        long accum = Math.max(0L, Math.min(accumTicks, cd - 1L));
        if (!equipped || lastDayTime < 0L) {
            return Math.max(1L, cd - accum);
        }
        long liveElapsed = Math.max(0L, nowDayTime - lastDayTime);
        long total = accum + liveElapsed;
        long gained = total / cd;
        if (cur + gained >= maxCharges) return 0L;
        return Math.max(1L, cd - (total % cd));
    }
}
