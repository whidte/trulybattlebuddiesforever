package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

import javax.annotation.Nullable;

/**
 * Non-recursive {@code trulybattlebuddiesforever:trait_proc} damage helper.
 * Preserves and restores the target's vanilla {@code invulnerableTime} so 6-pet simultaneous procs
 * never drop hits and never break normal attack i-frame protection.
 */
public final class TraitProcDamageUtil {
    public static final ResourceKey<DamageType> TRAIT_PROC_TYPE =
            ResourceKey.create(Registries.DAMAGE_TYPE, TrulyBattleBuddiesForever.rl("trait_proc"));
    public static final TagKey<DamageType> TRAIT_PROC_TAG =
            TagKey.create(Registries.DAMAGE_TYPE, TrulyBattleBuddiesForever.rl("trait_proc"));

    private static final ThreadLocal<Integer> IN_TRAIT_PROC_DEPTH = ThreadLocal.withInitial(() -> 0);

    private TraitProcDamageUtil() {}

    public static boolean isTraitProc(DamageSource source) {
        if (IN_TRAIT_PROC_DEPTH.get() > 0) return true;
        if (source == null) return false;
        return source.is(TRAIT_PROC_TAG) || source.is(TRAIT_PROC_TYPE);
    }

    public static boolean dealTraitProcDamage(LivingEntity pet, LivingEntity target,
                                              float rawAmount, float armorIgnoreRatio) {
        if (pet == null || target == null || !target.isAlive() || rawAmount <= 0.0f) return false;

        float finalAmount = rawAmount;
        float clampedIgnore = Math.max(0.0f, Math.min(1.0f, armorIgnoreRatio));
        if (clampedIgnore < 1.0f) {
            float targetArmor = (float) target.getArmorValue();
            float targetToughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
            float effectiveArmor = targetArmor * (1.0f - clampedIgnore);
            finalAmount = TraitMath.afterArmorReduction(rawAmount, effectiveArmor, targetToughness);
        }
        if (finalAmount <= 0.0f) return false;

        DamageSource source;
        try {
            var holder = pet.level().registryAccess()
                    .registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(TRAIT_PROC_TYPE);
            source = new DamageSource(holder, pet, pet);
        } catch (Exception e) {
            source = pet.damageSources().mobAttack(pet);
        }

        return applyNonRecursiveHurt(target, source, finalAmount);
    }

    /**
     * Deals non-recursive trait proc damage using a specific {@link DamageType} holder
     * (or normal physical mob attack damage if {@code damageType} is null).
     */
    public static boolean dealTypedTraitProcDamage(LivingEntity pet, LivingEntity target,
                                                   float amount, @Nullable Holder<DamageType> damageType) {
        if (pet == null || target == null || !target.isAlive() || amount <= 0.0f) return false;
        DamageSource source = damageType != null
                ? new DamageSource(damageType, pet, pet)
                : pet.damageSources().mobAttack(pet);
        return applyNonRecursiveHurt(target, source, amount);
    }

    private static boolean applyNonRecursiveHurt(LivingEntity target, DamageSource source, float amount) {
        int savedInvuln = target.invulnerableTime;
        target.invulnerableTime = 0;
        IN_TRAIT_PROC_DEPTH.set(IN_TRAIT_PROC_DEPTH.get() + 1);
        try {
            return target.hurt(source, amount);
        } finally {
            IN_TRAIT_PROC_DEPTH.set(Math.max(0, IN_TRAIT_PROC_DEPTH.get() - 1));
            target.invulnerableTime = savedInvuln;
        }
    }
}
