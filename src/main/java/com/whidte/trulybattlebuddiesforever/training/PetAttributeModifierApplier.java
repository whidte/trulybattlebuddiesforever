package com.whidte.trulybattlebuddiesforever.training;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.combat.CustomTraitEffectEngine;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybestfriends.network.PetIOUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.common.ForgeMod;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 1.20.1 Attribute modifier manager using deterministic UUIDs + Operation.
 */
public final class PetAttributeModifierApplier {
    private static final UUID TRAIT_TOUGHNESS_UUID = stableUuid("trait_armor_to_toughness");
    private static final UUID TRAIT_SPEED_UUID = stableUuid("trait_movement_speed_percent");
    private static final UUID TRAIT_FLYING_SPEED_UUID = stableUuid("trait_flying_speed_percent");
    private static final UUID TRAIT_STEP_HEIGHT_UUID = stableUuid("trait_step_height_bonus");
    private static final UUID TRAIT_FOLLOW_RANGE_UUID = stableUuid("trait_follow_range_bonus");

    private PetAttributeModifierApplier() {}

    public static UUID stableUuid(String name) {
        return UUID.nameUUIDFromBytes((TrulyBattleBuddiesForever.MOD_ID + ":" + name).getBytes(StandardCharsets.UTF_8));
    }

    public static UUID trainingModifierUuid(String attrId) {
        return stableUuid("train_" + attrId);
    }

    public static String trainingModifierDetailName(String attrId) {
        return TrulyBattleBuddiesForever.MOD_ID + ":train_" + attrId;
    }

    private static boolean isTrainingDetailName(String name, String attrId) {
        if (name == null || name.isEmpty()) return false;
        String safe = attrId.replace(':', '_').replace('.', '_').replace('/', '_');
        return name.equals(trainingModifierDetailName(attrId))
                || name.equals(TrulyBattleBuddiesForever.MOD_ID + ":train_" + safe);
    }

    public static double getAppliedTrainingBonus(LivingEntity pet, String attrId) {
        if (pet == null || attrId == null || attrId.isEmpty()) return 0.0;
        Attribute attr = PetStatCapService.resolveAttribute(attrId);
        if (attr == null) return 0.0;
        AttributeInstance inst = pet.getAttribute(attr);
        if (inst == null) return 0.0;
        AttributeModifier mod = inst.getModifier(trainingModifierUuid(attrId));
        return mod != null ? Math.max(0.0, mod.getAmount()) : 0.0;
    }

    public static void syncAll(LivingEntity pet, PetTraitData data, PetTraitData.RuntimeState runtime) {
        if (pet == null || data == null) return;
        syncTrainingModifiers(pet, data, 0.0, false);
        syncTraitPassiveModifiers(pet, data, runtime);
    }

    public static void syncAllWithOfflineHealthGain(LivingEntity pet, PetTraitData data,
                                                    PetTraitData.RuntimeState runtime) {
        if (pet == null || data == null) return;
        double prevAppliedMaxHp = getAppliedTrainingBonus(pet, "minecraft:generic.max_health");
        double targetMaxHp = PetStatCapService.isEntityBlacklisted(pet, null)
                ? 0.0
                : Math.max(0.0, data.getTrainedBonus("minecraft:generic.max_health"));
        double hpGain = Math.max(0.0, targetMaxHp - prevAppliedMaxHp);
        syncTrainingModifiers(pet, data, hpGain, hpGain > 1.0e-5);
        syncTraitPassiveModifiers(pet, data, runtime);
    }

    public static double computeAttributeTotal(double base, @Nullable ListTag modifiers) {
        double d0 = base;
        double multBaseSum = 0.0;
        double multTotalProd = 1.0;
        if (modifiers != null) {
            for (int i = 0; i < modifiers.size(); i++) {
                CompoundTag m = modifiers.getCompound(i);
                byte op = m.getByte("op");
                double amt = m.getDouble("amount");
                if (op == 0) {
                    d0 += amt;
                } else if (op == 1) {
                    multBaseSum += amt;
                } else if (op == 2) {
                    multTotalProd *= (1.0 + amt);
                }
            }
        }
        return d0 * (1.0 + multBaseSum) * multTotalProd;
    }

    private static ListTag readVanillaModifiersFromNbt(CompoundTag nbt, String attrId) {
        ListTag out = new ListTag();
        if (nbt == null) return out;
        String shortName = attrId.startsWith("minecraft:") ? attrId.substring(10) : attrId;
        if (nbt.contains("Attributes", Tag.TAG_LIST)) {
            ListTag list = nbt.getList("Attributes", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                String name = entry.getString("Name");
                if (!attrId.equals(name) && !shortName.equals(name)) continue;
                if (!entry.contains("Modifiers", Tag.TAG_LIST)) break;
                ListTag mods = entry.getList("Modifiers", Tag.TAG_COMPOUND);
                for (int j = 0; j < mods.size(); j++) {
                    CompoundTag m = mods.getCompound(j);
                    int opInt = m.getInt("Operation");
                    if (opInt < 0 || opInt > 2) continue;
                    CompoundTag conv = new CompoundTag();
                    conv.putString("name", m.getString("Name"));
                    conv.putByte("op", (byte) opInt);
                    conv.putDouble("amount", m.getDouble("Amount"));
                    out.add(conv);
                }
                break;
            }
        }
        return out;
    }

    /**
     * Idempotently projects persisted {@code TrainedBonus} values into TBF's client display NBT
     * ({@code TBF_Attributes}, {@code TBF_AttributeDetails}, {@code MaxHealth}, {@code Health})
     * so recalled and unloaded pets immediately reflect offline training in the sidebar.
     */
    public static void projectOfflineTrainingToClientNbt(CompoundTag src, CompoundTag client, PetTraitData data) {
        if (src == null || client == null || data == null) return;
        CompoundTag tbfAttrs = client.contains("TBF_Attributes", Tag.TAG_COMPOUND)
                ? client.getCompound("TBF_Attributes").copy()
                : new CompoundTag();
        CompoundTag detailsTag = client.contains("TBF_AttributeDetails", Tag.TAG_COMPOUND)
                ? client.getCompound("TBF_AttributeDetails").copy()
                : new CompoundTag();
        boolean modified = false;

        for (TraitConfig.TrainableAttributeConfig attrCfg : TraitConfigManager.get().attribute_training.trainable_attributes) {
            String attrId = attrCfg.attribute;
            String shortKey = PetStatCapService.toTbfAttributeKey(attrId);
            if (shortKey == null) continue;
            if (!PetStatCapService.hasAttribute(null, src, attrId)) continue;

            double bonus = Math.max(0.0, data.getTrainedBonus(attrId));
            String modName = trainingModifierDetailName(attrId);
            double base;
            double oldTotal;
            ListTag existingMods;

            if (detailsTag.contains(shortKey, Tag.TAG_COMPOUND)
                    && detailsTag.getCompound(shortKey).contains("base", Tag.TAG_ANY_NUMERIC)) {
                CompoundTag detail = detailsTag.getCompound(shortKey);
                base = detail.getDouble("base");
                existingMods = detail.contains("modifiers", Tag.TAG_LIST)
                        ? detail.getList("modifiers", Tag.TAG_COMPOUND).copy()
                        : new ListTag();
                oldTotal = tbfAttrs.contains(shortKey, Tag.TAG_ANY_NUMERIC)
                        ? tbfAttrs.getDouble(shortKey)
                        : computeAttributeTotal(base, existingMods);
            } else {
                if (bonus <= 1.0e-7) continue;
                base = PetStatCapService.readRawBase(null, src, attrId);
                existingMods = readVanillaModifiersFromNbt(src, attrId);
                oldTotal = tbfAttrs.contains(shortKey, Tag.TAG_ANY_NUMERIC)
                        ? tbfAttrs.getDouble(shortKey)
                        : computeAttributeTotal(base, existingMods);
            }

            ListTag newMods = new ListTag();
            for (int i = 0; i < existingMods.size(); i++) {
                CompoundTag m = existingMods.getCompound(i);
                if (!isTrainingDetailName(m.getString("name"), attrId)) {
                    newMods.add(m.copy());
                }
            }
            if (bonus <= 1.0e-7 && newMods.size() == existingMods.size()) {
                continue;
            }
            if (bonus > 1.0e-7) {
                CompoundTag trainMod = new CompoundTag();
                trainMod.putString("name", modName);
                trainMod.putByte("op", (byte) 0);
                trainMod.putDouble("amount", bonus);
                newMods.add(trainMod);
            }

            double newTotal = PetStatCapService.sanitizeAttributeValue(attrId, computeAttributeTotal(base, newMods));
            tbfAttrs.putDouble(shortKey, newTotal);

            CompoundTag updatedDetail = new CompoundTag();
            updatedDetail.putDouble("base", base);
            if (!newMods.isEmpty()) {
                updatedDetail.put("modifiers", newMods);
            }
            detailsTag.put(shortKey, updatedDetail);
            modified = true;

            if ("max_health".equals(shortKey)) {
                client.putFloat("MaxHealth", (float) newTotal);
                double hpGain = newTotal - oldTotal;
                if (hpGain > 1.0e-5) {
                    float curHp = PetIOUtil.healthFrom(client);
                    if (curHp > 0.0F) {
                        client.putFloat("Health", (float) Math.min(newTotal, curHp + hpGain));
                    }
                }
            }
        }

        if (modified) {
            client.put("TBF_Attributes", tbfAttrs);
            client.put("TBF_AttributeDetails", detailsTag);
        }
    }

    public static void syncTrainingModifiers(LivingEntity pet, PetTraitData data,
                                             double healthDeltaToHeal, boolean healAlive) {
        TraitConfig config = TraitConfigManager.get();
        boolean blacklisted = PetStatCapService.isEntityBlacklisted(pet, null);
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            Attribute attribute = PetStatCapService.resolveAttribute(attr.attribute);
            if (attribute == null) continue;
            AttributeInstance inst = pet.getAttribute(attribute);
            if (inst == null) continue;
            UUID uuid = trainingModifierUuid(attr.attribute);
            double bonus = blacklisted ? 0.0 : data.getTrainedBonus(attr.attribute);
            inst.removeModifier(uuid);
            if (bonus > 1.0e-7) {
                inst.addPermanentModifier(new AttributeModifier(
                        uuid, TrulyBattleBuddiesForever.MOD_ID + ":train_" + attr.attribute,
                        bonus, AttributeModifier.Operation.ADDITION));
            }
        }
        if (!blacklisted && healAlive && healthDeltaToHeal > 0.0 && pet.isAlive()) {
            pet.heal((float) healthDeltaToHeal);
        }
    }

    public static boolean verifyTrainingModifierApplied(LivingEntity pet, String attrId,
                                                        double expectedBonus, double beforeValue) {
        if (pet == null || attrId == null || expectedBonus <= 1.0e-7) return false;
        Attribute attr = PetStatCapService.resolveAttribute(attrId);
        if (attr == null) return false;
        AttributeInstance inst = pet.getAttribute(attr);
        if (inst == null) return false;
        AttributeModifier mod = inst.getModifier(trainingModifierUuid(attrId));
        if (mod == null || Math.abs(mod.getAmount() - expectedBonus) > 1.0e-5) return false;
        if (Double.isNaN(beforeValue)) return true;
        return inst.getValue() > beforeValue + 1.0e-6;
    }

    public static void syncTraitPassiveModifiers(LivingEntity pet, PetTraitData data, PetTraitData.RuntimeState runtime) {
        TraitConfig config = TraitConfigManager.get();
        boolean active = !PetStatCapService.isEntityBlacklisted(pet, null);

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

        int speedTier = active ? data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":movement_speed_percent") : 0;
        AttributeInstance speedInst = pet.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedInst != null) {
            speedInst.removeModifier(TRAIT_SPEED_UUID);
            double mult = 0.0;
            if (speedTier > 0) {
                double preTraitSpeed = speedInst.getValue();
                mult = TraitMath.computeEffectiveSpeedPercent(config, speedTier, preTraitSpeed);
                if (mult > 1.0e-6) {
                    speedInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_SPEED_UUID, "tbbf_movement_speed_percent",
                            mult, AttributeModifier.Operation.MULTIPLY_BASE));
                }
            }
        }
        AttributeInstance flyingInst = pet.getAttribute(Attributes.FLYING_SPEED);
        if (flyingInst != null) {
            flyingInst.removeModifier(TRAIT_FLYING_SPEED_UUID);
            if (speedTier > 0) {
                double flyMult = TraitMath.computeEffectiveFlyingSpeedPercent(config, speedTier);
                if (flyMult > 1.0e-6) {
                    flyingInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_FLYING_SPEED_UUID, "tbbf_flying_speed_percent",
                            flyMult, AttributeModifier.Operation.MULTIPLY_BASE));
                }
            }
        }
        AttributeInstance stepInst = pet.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (stepInst != null) {
            stepInst.removeModifier(TRAIT_STEP_HEIGHT_UUID);
            if (speedTier > 0) {
                double stepBonus = TraitMath.computeStepHeightBonus(config, speedTier);
                if (stepBonus > 1.0e-5) {
                    stepInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_STEP_HEIGHT_UUID, "tbbf_step_height_bonus",
                            stepBonus, AttributeModifier.Operation.ADDITION));
                }
            }
        }

        AttributeInstance followInst = pet.getAttribute(Attributes.FOLLOW_RANGE);
        if (followInst != null) {
            int tier = active ? data.getEquippedTier(TrulyBattleBuddiesForever.MOD_ID + ":follow_range_bonus") : 0;
            followInst.removeModifier(TRAIT_FOLLOW_RANGE_UUID);
            double bonus = 0.0;
            if (tier > 0) {
                double baseRange = followInst.getBaseValue();
                bonus = TraitMath.computeEffectiveFollowRangeBonus(config, tier, baseRange);
                if (bonus > 1.0e-5) {
                    followInst.addPermanentModifier(new AttributeModifier(
                            TRAIT_FOLLOW_RANGE_UUID, "tbbf_follow_range_bonus",
                            bonus, AttributeModifier.Operation.ADDITION));
                }
            }
        }

        // 4. Datapack custom attribute_modifier traits
        boolean customDataChanged = CustomTraitEffectEngine.syncCustomAttributeModifiers(pet, data, active);
        if (customDataChanged) {
            PetRuntimeCache.writeData(pet, data);
        }
    }

    public static void applyToughnessModifier(LivingEntity pet, double bonus,
                                              @Nullable PetTraitData.RuntimeState runtime) {
        AttributeInstance toughnessInst = pet.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughnessInst == null) return;
        double clamped = Math.max(0.0, bonus);
        boolean hasStaleZero = clamped <= 1.0e-5 && toughnessInst.getModifier(TRAIT_TOUGHNESS_UUID) != null;
        if (runtime == null || hasStaleZero || Double.isNaN(runtime.lastAppliedToughness)
                || Math.abs(clamped - runtime.lastAppliedToughness) > 1.0e-4) {
            toughnessInst.removeModifier(TRAIT_TOUGHNESS_UUID);
            if (clamped > 1.0e-5) {
                toughnessInst.addPermanentModifier(new AttributeModifier(
                        TRAIT_TOUGHNESS_UUID, "tbbf_armor_to_toughness",
                        clamped, AttributeModifier.Operation.ADDITION));
            }
            if (runtime != null) runtime.lastAppliedToughness = clamped;
        }
    }

    public static boolean syncToughnessShield(LivingEntity pet, PetTraitData data,
                                              @Nullable PetTraitData.RuntimeState runtime,
                                              double desiredShield, boolean updateAbsorptionAmount) {
        double target = Math.max(0.0, desiredShield);
        double prevApplied = Math.max(0.0, data.toughnessShieldApplied);
        boolean dataChanged = Math.abs(target - prevApplied) > 1.0e-6;

        if (target <= 1.0e-5 && prevApplied <= 1.0e-5) {
            data.toughnessShieldApplied = 0.0;
            applyToughnessModifier(pet, 0.0, runtime);
            return dataChanged;
        }

        if (updateAbsorptionAmount) {
            double externalAbs = Math.max(0.0, pet.getAbsorptionAmount() - prevApplied);
            float newTotalAbs = (float) Math.max(0.0, externalAbs + target);
            if (Math.abs(newTotalAbs - pet.getAbsorptionAmount()) > 1.0e-4f || dataChanged) {
                pet.setAbsorptionAmount(newTotalAbs);
            }
        }
        // When updateAbsorptionAmount == false, LivingDamageEvent in 1.20.1 runs before vanilla subtracts absorbed damage.

        data.toughnessShieldApplied = target;
        applyToughnessModifier(pet, target, runtime);
        return dataChanged;
    }

    public static boolean clearToughnessShield(LivingEntity pet, PetTraitData data,
                                               @Nullable PetTraitData.RuntimeState runtime) {
        return syncToughnessShield(pet, data, runtime, 0.0, true);
    }
}
