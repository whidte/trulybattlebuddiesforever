package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Shared outgoing-attack pipeline for pets (called by version-specific event listeners).
 * Strict order:
 * 1. Non-recursion gate for {@code trait_proc} (skip steps 2-3, go straight to lifesteal at 0.40x).
 * 2. Overflow armor penetration (pre-mitigation).
 * 3. Short burst detonation (periodic bonus damage + cooldown CDR on hit).
 * 4. Uncapped lifesteal (valid hit damage = min(dealtDmg, targetPreHitHp)).
 */
public final class PetAttackEventHandler {
    private PetAttackEventHandler() {}

    /**
     * Pre-hurt hook: marks combat activity and records recent pet attack for DoT attribution.
     */
    public static void handleIncomingAttack(LivingEntity pet, LivingEntity target) {
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return;
        PetTraitData data = PetRuntimeCache.readData(pet);
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        TraitConfig config = TraitConfigManager.get();

        rt.markCombatActivity(pet.level().getGameTime(), data, config);
        PetEffectSourceTracker.recordRecentPetAttack(target, pet);

        PetRuntimeCache.writeData(pet, data);
    }

    /**
     * Pre-mitigation hook: applies overflow_armor_penetration.
     */
    public static float handlePreMitigationDamage(LivingEntity pet, LivingEntity target,
                                                  DamageSource source, float damage) {
        if (TraitProcDamageUtil.isTraitProc(source) || PetStatCapService.isEntityBlacklisted(pet, null)) return damage;
        PetTraitData data = PetRuntimeCache.readData(pet);

        float modified = CustomTraitEffectEngine.applyPreMitigationDamageMultipliers(pet, target, data, damage);
        int penTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":overflow_armor_penetration");
        if (penTier <= 0) return modified;
        TraitConfig config = TraitConfigManager.get();
        float armor = (float) target.getArmorValue();
        float toughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        return TraitMath.computeOverflowArmorPenDamage(config, penTier, modified, armor, toughness);
    }

    /**
     * Post-damage hook: handles short_burst_detonation & lifesteal (uncapped).
     */
    public static void handlePostAttack(LivingEntity pet, LivingEntity target,
                                        DamageSource source, float dealtDmg, float targetPreHitHp) {
        if (PetStatCapService.isEntityBlacklisted(pet, null)) return;
        PetTraitData data = PetRuntimeCache.readData(pet);
        PetTraitData.RuntimeState rt = PetRuntimeCache.get(pet.getUUID());
        TraitConfig config = TraitConfigManager.get();
        boolean isProc = TraitProcDamageUtil.isTraitProc(source);

        // Steps 2-3 skipped for trait_proc to guarantee zero recursion
        if (!isProc && pet.level() instanceof ServerLevel level) {
            long now = level.getGameTime();
            int windowTicks = Math.max(1, (int) Math.round(config.short_burst_detonation.record_seconds * 20.0));
            int burstTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":short_burst_detonation");
            boolean readyToDetonate = burstTier > 0
                    && data.detonationCooldownTicks <= 0
                    && rt.combatStartGameTick >= 0L
                    && (now - rt.combatStartGameTick) >= windowTicks
                    && target.isAlive();
            Holder<DamageType> dominantType = readyToDetonate
                    ? rt.resolveDominantDamageType(now, windowTicks)
                    : null;
            if (dealtDmg > 0.0f && source != null) {
                rt.recordDamageSample(now, source.typeHolder(), dealtDmg, windowTicks);
            }
            if (readyToDetonate) {
                PetCombatTickHandler.executeDetonation(pet, level, target, data, config, burstTier, dominantType);
            } else if (burstTier > 0 && dealtDmg > 0.0f && data.detonationCooldownTicks > 0 && data.cdrIcdTicks <= 0) {
                double cdrSec = TraitConfig.pickTier(config.short_burst_detonation.cdr_per_hit_seconds, burstTier);
                int cdrTicks = Math.max(0, (int) Math.round(cdrSec * 20.0));
                if (cdrTicks > 0) {
                    data.detonationCooldownTicks = Math.max(0, data.detonationCooldownTicks - cdrTicks);
                    data.cdrIcdTicks = Math.max(1, config.short_burst_detonation.cdr_icd_ticks);
                }
            }
            CustomTraitEffectEngine.handlePostAttackCustomEffects(pet, target, level, data, rt);
        }

        // Step 4: Uncapped lifesteal (no CD, accumulated & applied every tick)
        int lifeTier = data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":lifesteal");
        if (lifeTier > 0 && pet.isAlive()) {
            double heal = TraitMath.computeLifestealHeal(
                    config, lifeTier, dealtDmg, targetPreHitHp, isProc);
            if (heal > 0.0) {
                rt.pendingLifestealHeal += heal;
            }
        }

        PetRuntimeCache.writeData(pet, data);
    }
}
