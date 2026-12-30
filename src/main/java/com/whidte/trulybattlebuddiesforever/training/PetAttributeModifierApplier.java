package com.whidte.trulybattlebuddiesforever.training;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.combat.CustomTraitEffectEngine;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import javax.annotation.Nullable;

/**
 * 1.21.1 Attribute modifier manager using namespaced {@link ResourceLocation} IDs
 * and syncing {@code generic.max_absorption} before writing absorption amounts.
 */
public final class PetAttributeModifierApplier {
    private static final String MOD_PREFIX = "train_";
    private static final ResourceLocation TRAIT_TOUGHNESS_ID = TrulyBattleBuddiesForever.rl("trait_armor_to_toughness");
    private static final ResourceLocation TRAIT_SPEED_ID = TrulyBattleBuddiesForever.rl("trait_movement_speed_percent");
    private static final ResourceLocation TRAIT_FLYING_SPEED_ID = TrulyBattleBuddiesForever.rl("trait_flying_speed_percent");
    private static final ResourceLocation TRAIT_STEP_HEIGHT_ID = TrulyBattleBuddiesForever.rl("trait_step_height_bonus");
    private static final ResourceLocation TRAIT_FOLLOW_RANGE_ID = TrulyBattleBuddiesForever.rl("trait_follow_range_bonus");
    private static final ResourceLocation TRAIT_MAX_ABSORPTION_ID = TrulyBattleBuddiesForever.rl("trait_max_absorption");
    private static final ResourceLocation TRAIT_TOUGHNESS_MAX_ABSORPTION_ID =
            TrulyBattleBuddiesForever.rl("trait_toughness_max_absorption");

    private PetAttributeModifierApplier() {}

    public static ResourceLocation trainingModifierId(String attrId) {
        String safe = attrId.replace(':', '_').replace('.', '_').replace('/', '_');
        return TrulyBattleBuddiesForever.rl(MOD_PREFIX + safe);
    }

    public static void syncAll(LivingEntity pet, PetTraitData data, PetTraitData.RuntimeState runtime) {
        if (pet == null || data == null) return;
        syncTrainingModifiers(pet, data, 0.0, false);
        syncTraitPassiveModifiers(pet, data, runtime);
    }

    public static void syncTrainingModifiers(LivingEntity pet, PetTraitData data,
                                             double healthDeltaToHeal, boolean healAlive) {
        TraitConfig config = TraitConfigManager.get();
        boolean blacklisted = PetStatCapService.isEntityBlacklisted(pet, null);
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            Holder<Attribute> holder = PetStatCapService.resolveAttribute(attr.attribute);
            if (holder == null) continue;
            AttributeInstance inst = pet.getAttribute(holder);
            if (inst == null) continue;
            ResourceLocation id = trainingModifierId(attr.attribute);
            double bonus = blacklisted ? 0.0 : data.getTrainedBonus(attr.attribute);
            inst.removeModifier(id);
            if (bonus > 1.0e-7) {
                inst.addPermanentModifier(new AttributeModifier(id, bonus, AttributeModifier.Operation.ADD_VALUE));
            }
        }
        if (!blacklisted && healAlive && healthDeltaToHeal > 0.0 && pet.isAlive()) {
            pet.heal((float) healthDeltaToHeal);
        }
    }

    public static boolean verifyTrainingModifierApplied(LivingEntity pet, String attrId,
                                                        double expectedBonus, double beforeValue) {
        if (pet == null || attrId == null || expectedBonus <= 1.0e-7) return false;
        Holder<Attribute> holder = PetStatCapService.resolveAttribute(attrId);
        if (holder == null) return false;
        AttributeInstance inst = pet.getAttribute(holder);
        if (inst == null) return false;
        AttributeModifier mod = inst.getModifier(trainingModifierId(attrId));
        if (mod == null || Math.abs(mod.amount() - expectedBonus) > 1.0e-5) return false;
        if (Double.isNaN(beforeValue)) return true;
        return inst.getValue() > beforeValue + 1.0e-6;
    }

    public static void syncTraitPassiveModifiers(LivingEntity pet, PetTraitData data, PetTraitData.RuntimeState runtime) {
        TraitConfig config = TraitConfigManager.get();
        boolean active = !PetStatCapService.isEntityBlacklisted(pet, null);

        // 1. armor_to_toughness (NO cap! Synced 1:1 with yellow-heart shield)
        int toughTier = active ? data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":armor_to_toughness") : 0;
        boolean toughDataChanged;
        if (toughTier <= 0) {
            toughDataChanged = clearToughnessShield(pet, data, runtime);
        } else {
            double armor = pet.getAttributeValue(Attributes.ARMOR);
            double maxShield = TraitMath.computeArmorToToughness(config, toughTier, armor);
            double desired = TraitMath.computeActiveToughnessShield(
                    maxShield, data.toughnessShieldDamageTaken, data.toughnessShieldBreakCooldownTicks);
            toughDataChanged = syncToughnessShield(pet, data, runtime, desired, true);
        }
        if (toughDataChanged) {
            PetRuntimeCache.writeData(pet, data);
        }

        // 2. movement_speed_percent (ADD_MULTIPLIED_BASE, same-source 0.20 cap, final soft cap 0.45) + step_height
        int speedTier = active ? data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":movement_speed_percent") : 0;
        AttributeInstance speedInst = pet.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedInst != null) {
            speedInst.removeModifier(TRAIT_SPEED_ID);
            double mult = 0.0;
            if (speedTier > 0) {
                double preTraitSpeed = speedInst.getValue();
                mult = TraitMath.computeEffectiveSpeedPercent(config, speedTier, preTraitSpeed);
                if (mult > 1.0e-6) {
                    speedInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_SPEED_ID, mult, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
                }
            }
        }
        AttributeInstance flyingInst = pet.getAttribute(Attributes.FLYING_SPEED);
        if (flyingInst != null) {
            flyingInst.removeModifier(TRAIT_FLYING_SPEED_ID);
            if (speedTier > 0) {
                double flyMult = TraitMath.computeEffectiveFlyingSpeedPercent(config, speedTier);
                if (flyMult > 1.0e-6) {
                    flyingInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_FLYING_SPEED_ID, flyMult, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
                }
            }
        }
        AttributeInstance stepInst = pet.getAttribute(Attributes.STEP_HEIGHT);
        if (stepInst != null) {
            stepInst.removeModifier(TRAIT_STEP_HEIGHT_ID);
            if (speedTier > 0) {
                double stepBonus = TraitMath.computeStepHeightBonus(config, speedTier);
                if (stepBonus > 1.0e-5) {
                    stepInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_STEP_HEIGHT_ID, stepBonus, AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }

        // 3. follow_range_bonus (ADD_VALUE, final total hard cap 22.0)
        AttributeInstance followInst = pet.getAttribute(Attributes.FOLLOW_RANGE);
        if (followInst != null) {
            int tier = active ? data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":follow_range_bonus") : 0;
            followInst.removeModifier(TRAIT_FOLLOW_RANGE_ID);
            double bonus = 0.0;
            if (tier > 0) {
                double baseRange = followInst.getBaseValue();
                bonus = TraitMath.computeEffectiveFollowRangeBonus(config, tier, baseRange);
                if (bonus > 1.0e-5) {
                    followInst.addPermanentModifier(
                            new AttributeModifier(TRAIT_FOLLOW_RANGE_ID, bonus, AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }

        // 4. Legacy absorption_shield cleanup (now Persistent Regeneration)
        clearLegacyAbsorptionShield(pet);

        // 5. Datapack custom attribute_modifier traits
        boolean customDataChanged = CustomTraitEffectEngine.syncCustomAttributeModifiers(pet, data, active);
        if (customDataChanged) {
            PetRuntimeCache.writeData(pet, data);
        }
    }

    public static void clearLegacyAbsorptionShield(LivingEntity pet) {
        AttributeInstance maxAbs = pet.getAttribute(Attributes.MAX_ABSORPTION);
        if (maxAbs == null) return;
        AttributeModifier mod = maxAbs.getModifier(TRAIT_MAX_ABSORPTION_ID);
        if (mod != null) {
            double oldAmt = Math.max(0.0, mod.amount());
            maxAbs.removeModifier(TRAIT_MAX_ABSORPTION_ID);
            if (oldAmt > 1.0e-5) {
                pet.setAbsorptionAmount(Math.max(0.0F, pet.getAbsorptionAmount() - (float) oldAmt));
            }
        }
    }

    public static void applyToughnessModifier(LivingEntity pet, double bonus,
                                              @Nullable PetTraitData.RuntimeState runtime) {
        AttributeInstance toughnessInst = pet.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughnessInst == null) return;
        double clamped = Math.max(0.0, bonus);
        boolean hasStaleZero = clamped <= 1.0e-5 && toughnessInst.getModifier(TRAIT_TOUGHNESS_ID) != null;
        if (runtime == null || hasStaleZero || Double.isNaN(runtime.lastAppliedToughness)
                || Math.abs(clamped - runtime.lastAppliedToughness) > 1.0e-4) {
            toughnessInst.removeModifier(TRAIT_TOUGHNESS_ID);
            if (clamped > 1.0e-5) {
                toughnessInst.addPermanentModifier(
                        new AttributeModifier(TRAIT_TOUGHNESS_ID, clamped, AttributeModifier.Operation.ADD_VALUE));
            }
            if (runtime != null) runtime.lastAppliedToughness = clamped;
        }
    }

    public static void setToughnessMaxAbsorption(LivingEntity pet, double amount) {
        AttributeInstance maxAbs = pet.getAttribute(Attributes.MAX_ABSORPTION);
        if (maxAbs == null) return;
        maxAbs.removeModifier(TRAIT_TOUGHNESS_MAX_ABSORPTION_ID);
        if (amount > 1.0e-4) {
            maxAbs.addPermanentModifier(new AttributeModifier(
                    TRAIT_TOUGHNESS_MAX_ABSORPTION_ID, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    public static boolean syncToughnessShield(LivingEntity pet, PetTraitData data,
                                              @Nullable PetTraitData.RuntimeState runtime,
                                              double desiredShield, boolean updateAbsorptionAmount) {
        double target = Math.max(0.0, desiredShield);
        double prevApplied = Math.max(0.0, data.toughnessShieldApplied);
        boolean dataChanged = Math.abs(target - prevApplied) > 1.0e-6;

        if (target <= 1.0e-5 && prevApplied <= 1.0e-5) {
            setToughnessMaxAbsorption(pet, 0.0);
            data.toughnessShieldApplied = 0.0;
            applyToughnessModifier(pet, 0.0, runtime);
            return dataChanged;
        }

        if (updateAbsorptionAmount) {
            double externalAbs = Math.max(0.0, pet.getAbsorptionAmount() - prevApplied);
            setToughnessMaxAbsorption(pet, target);
            float newTotalAbs = (float) Math.max(0.0, externalAbs + target);
            if (Math.abs(newTotalAbs - pet.getAbsorptionAmount()) > 1.0e-4f || dataChanged) {
                pet.setAbsorptionAmount(newTotalAbs);
            }
        } else {
            // Called post-hurt after vanilla already subtracted absorbed damage.
            setToughnessMaxAbsorption(pet, target);
        }

        data.toughnessShieldApplied = target;
        applyToughnessModifier(pet, target, runtime);
        return dataChanged;
    }

    public static boolean clearToughnessShield(LivingEntity pet, PetTraitData data,
                                               @Nullable PetTraitData.RuntimeState runtime) {
        return syncToughnessShield(pet, data, runtime, 0.0, true);
    }
}
