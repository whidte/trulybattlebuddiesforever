package com.whidte.trulybattlebuddiesforever.combat;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 1.21.1 execution engine for pure datapack-defined trait effects ({@code "effects": [...]}).
 */
public final class CustomTraitEffectEngine {
    private CustomTraitEffectEngine() {}

    public static ResourceLocation customAttrModifierId(String traitId, int effectIdx) {
        String raw = traitId + "#" + effectIdx;
        UUID hash = UUID.nameUUIDFromBytes(raw.getBytes(StandardCharsets.UTF_8));
        return TrulyBattleBuddiesForever.rl("custom_trait_" + hash.toString().replace("-", ""));
    }

    public static boolean syncCustomAttributeModifiers(LivingEntity pet, PetTraitData data, boolean active) {
        if (pet == null || data == null) return false;
        Map<String, String> desired = new LinkedHashMap<>();

        if (active) {
            for (String traitId : data.equippedTraits.values()) {
                if (traitId == null || traitId.isEmpty()) continue;
                PetTraitDefinition def = PetTraitManager.get(traitId);
                if (def == null || def.effects().isEmpty()) continue;
                int tier = data.getUnlockedTier(traitId);
                if (tier <= 0) continue;

                List<PetTraitDefinition.TraitEffect> effects = def.effects();
                for (int i = 0; i < effects.size(); i++) {
                    PetTraitDefinition.TraitEffect eff = effects.get(i);
                    if (!"attribute_modifier".equals(eff.type()) || eff.attribute().isEmpty()) continue;

                    Holder<Attribute> holder = PetStatCapService.resolveAttribute(eff.attribute());
                    if (holder == null) continue;
                    AttributeInstance inst = pet.getAttribute(holder);
                    if (inst == null) continue;

                    double amount = eff.pickAmount(tier, 0.0);
                    ResourceLocation modId = customAttrModifierId(traitId, i);
                    String key = modId.toString();
                    inst.removeModifier(modId);
                    if (Math.abs(amount) > 1.0e-7) {
                        inst.addPermanentModifier(new AttributeModifier(modId, amount, parseOperation(eff.operation())));
                        desired.put(key, eff.attribute());
                    }
                }
            }
        }

        // Sweep any previously persisted custom modifiers no longer desired (survives relog/recall).
        for (Map.Entry<String, String> prev : data.appliedCustomAttributes.entrySet()) {
            if (!desired.containsKey(prev.getKey())) {
                removeModifierByKey(pet, prev.getKey(), prev.getValue());
            }
        }
        // Also sweep all currently loaded datapack attribute_modifier definitions for pre-migration saves.
        for (PetTraitDefinition def : PetTraitManager.all()) {
            List<PetTraitDefinition.TraitEffect> effects = def.effects();
            for (int i = 0; i < effects.size(); i++) {
                PetTraitDefinition.TraitEffect eff = effects.get(i);
                if (!"attribute_modifier".equals(eff.type()) || eff.attribute().isEmpty()) continue;
                String modKey = customAttrModifierId(def.id(), i).toString();
                if (!desired.containsKey(modKey)) {
                    removeModifierByKey(pet, modKey, eff.attribute());
                }
            }
        }

        boolean changed = !data.appliedCustomAttributes.equals(desired);
        if (changed) {
            data.appliedCustomAttributes.clear();
            data.appliedCustomAttributes.putAll(desired);
        }
        return changed;
    }

    private static void removeModifierByKey(LivingEntity pet, String modIdStr, String attrId) {
        ResourceLocation modId = ResourceLocation.tryParse(modIdStr);
        if (modId == null) return;
        Holder<Attribute> holder = PetStatCapService.resolveAttribute(attrId);
        if (holder == null) return;
        AttributeInstance inst = pet.getAttribute(holder);
        if (inst != null) {
            inst.removeModifier(modId);
        }
    }

    public static void tickCustomTraits(LivingEntity pet, ServerLevel level, PetTraitData data,
                                        PetTraitData.RuntimeState rt, TraitConfig config) {
        long now = level.getGameTime();
        for (String traitId : data.equippedTraits.values()) {
            if (traitId == null || traitId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(traitId);
            if (def == null || def.effects().isEmpty()) continue;
            int tier = data.getUnlockedTier(traitId);
            if (tier <= 0) continue;

            List<PetTraitDefinition.TraitEffect> effects = def.effects();
            for (int i = 0; i < effects.size(); i++) {
                PetTraitDefinition.TraitEffect eff = effects.get(i);
                if ("passive_mob_effect".equals(eff.type())) {
                    if (now % Math.max(1, eff.intervalTicks()) != 0L) continue;
                    boolean inCombat = data.isInCombat(now, config);
                    if (eff.onlyInCombat() && !inCombat) continue;
                    if (eff.onlyOutOfCombat() && inCombat) continue;
                    applyMobEffect(pet, pet, eff.effect(), eff.pickDurationTicks(tier),
                            eff.pickAmplifier(tier), eff.ambient(), eff.showParticles());
                } else if ("periodic_heal".equals(eff.type())) {
                    if (now % Math.max(1, eff.intervalTicks()) != 0L) continue;
                    boolean inCombat = data.isInCombat(now, config);
                    if (eff.onlyInCombat() && !inCombat) continue;
                    if (eff.onlyOutOfCombat() && inCombat) continue;
                    double heal = eff.pickAmount(tier, 0.0) + pet.getMaxHealth() * eff.pickMaxHpRatio(tier);
                    if (heal > 1.0e-5 && pet.getHealth() < pet.getMaxHealth()) {
                        pet.heal((float) heal);
                    }
                }
            }
        }
    }

    public static float applyPreMitigationDamageMultipliers(LivingEntity pet, LivingEntity target,
                                                            PetTraitData data,
                                                            float damage) {
        if (damage <= 0.0f) return damage;
        double bonusMult = 0.0;
        double targetHpRatio = target.getMaxHealth() > 0.0f ? (target.getHealth() / target.getMaxHealth()) : 1.0;
        double selfHpRatio = pet.getMaxHealth() > 0.0f ? (pet.getHealth() / pet.getMaxHealth()) : 1.0;

        for (String traitId : data.equippedTraits.values()) {
            if (traitId == null || traitId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(traitId);
            if (def == null || def.effects().isEmpty()) continue;
            int tier = data.getUnlockedTier(traitId);
            if (tier <= 0) continue;

            for (PetTraitDefinition.TraitEffect eff : def.effects()) {
                if (!"on_attack_damage_multiplier".equals(eff.type())) continue;
                if (eff.targetHpBelowRatio() > 0.0 && targetHpRatio > eff.targetHpBelowRatio()) continue;
                if (eff.targetHpAboveRatio() > 0.0 && targetHpRatio < eff.targetHpAboveRatio()) continue;
                if (eff.selfHpBelowRatio() > 0.0 && selfHpRatio > eff.selfHpBelowRatio()) continue;
                bonusMult += eff.pickAmount(tier, 0.0);
            }
        }
        return (float) Math.max(0.0, damage * (1.0 + bonusMult));
    }

    public static void handlePostAttackCustomEffects(LivingEntity pet, LivingEntity target, ServerLevel level,
                                                     PetTraitData data, PetTraitData.RuntimeState rt) {
        long now = level.getGameTime();
        double targetHpRatio = target.getMaxHealth() > 0.0f ? (target.getHealth() / target.getMaxHealth()) : 1.0;
        double selfHpRatio = pet.getMaxHealth() > 0.0f ? (pet.getHealth() / pet.getMaxHealth()) : 1.0;

        for (String traitId : data.equippedTraits.values()) {
            if (traitId == null || traitId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(traitId);
            if (def == null || def.effects().isEmpty()) continue;
            int tier = data.getUnlockedTier(traitId);
            if (tier <= 0) continue;

            List<PetTraitDefinition.TraitEffect> effects = def.effects();
            for (int i = 0; i < effects.size(); i++) {
                PetTraitDefinition.TraitEffect eff = effects.get(i);
                if (!"on_attack_mob_effect".equals(eff.type()) && !"on_attack_bonus_damage".equals(eff.type())) {
                    continue;
                }
                if (eff.targetHpBelowRatio() > 0.0 && targetHpRatio > eff.targetHpBelowRatio()) continue;
                if (eff.targetHpAboveRatio() > 0.0 && targetHpRatio < eff.targetHpAboveRatio()) continue;
                if (eff.selfHpBelowRatio() > 0.0 && selfHpRatio > eff.selfHpBelowRatio()) continue;

                String cdKey = traitId + "#" + i;
                if (!isOffCooldown(rt, cdKey, now)) continue;
                double chance = eff.pickChance(tier);
                if (chance < 1.0 && pet.getRandom().nextDouble() >= chance) continue;

                boolean triggered = false;
                if ("on_attack_mob_effect".equals(eff.type())) {
                    LivingEntity recipient = "self".equals(eff.target()) ? pet : target;
                    if (recipient.isAlive()) {
                        triggered = applyMobEffect(recipient, pet, eff.effect(), eff.pickDurationTicks(tier),
                                eff.pickAmplifier(tier), eff.ambient(), eff.showParticles());
                    }
                } else if ("on_attack_bonus_damage".equals(eff.type())) {
                    if (target.isAlive() && !target.isRemoved()) {
                        double atk = pet.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)
                                ? pet.getAttributeValue(Attributes.ATTACK_DAMAGE) : 1.0;
                        double dmg = eff.pickAmount(tier, 0.0)
                                + atk * eff.pickAttackRatio(tier)
                                + target.getMaxHealth() * eff.pickTargetMaxHpRatio(tier);
                        if (eff.setFireSeconds() > 0) {
                            target.igniteForSeconds(eff.setFireSeconds());
                            triggered = true;
                        }
                        if (dmg > 1.0e-5) {
                            float ignore = (float) Math.max(0.0, Math.min(1.0, eff.armorIgnoreRatio()));
                            TraitProcDamageUtil.dealTraitProcDamage(pet, target, (float) dmg, ignore);
                            triggered = true;
                        }
                    }
                }

                if (triggered) {
                    setCooldown(rt, cdKey, now, eff.pickCooldownSeconds(tier));
                }
            }
        }
    }

    public static float applyPreAbsorptionDamageReduction(LivingEntity pet, PetTraitData data,
                                                          float damage) {
        if (damage <= 0.0f) return damage;
        double totalReduction = 0.0;
        double selfHpRatio = pet.getMaxHealth() > 0.0f ? (pet.getHealth() / pet.getMaxHealth()) : 1.0;

        for (String traitId : data.equippedTraits.values()) {
            if (traitId == null || traitId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(traitId);
            if (def == null || def.effects().isEmpty()) continue;
            int tier = data.getUnlockedTier(traitId);
            if (tier <= 0) continue;

            for (PetTraitDefinition.TraitEffect eff : def.effects()) {
                if (!"on_hurt_damage_reduction".equals(eff.type())) continue;
                if (eff.selfHpBelowRatio() > 0.0 && selfHpRatio > eff.selfHpBelowRatio()) continue;
                totalReduction += eff.pickAmount(tier, 0.0);
            }
        }
        double clamped = Math.max(0.0, Math.min(0.85, totalReduction));
        return (float) (damage * (1.0 - clamped));
    }

    public static void handlePostHurtCustomEffects(LivingEntity pet, @Nullable LivingEntity attacker, ServerLevel level,
                                                   PetTraitData data, PetTraitData.RuntimeState rt,
                                                   float incomingDamage) {
        long now = level.getGameTime();
        double selfHpRatio = pet.getMaxHealth() > 0.0f ? (pet.getHealth() / pet.getMaxHealth()) : 1.0;

        for (String traitId : data.equippedTraits.values()) {
            if (traitId == null || traitId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(traitId);
            if (def == null || def.effects().isEmpty()) continue;
            int tier = data.getUnlockedTier(traitId);
            if (tier <= 0) continue;

            List<PetTraitDefinition.TraitEffect> effects = def.effects();
            for (int i = 0; i < effects.size(); i++) {
                PetTraitDefinition.TraitEffect eff = effects.get(i);
                if (!"on_hurt_mob_effect".equals(eff.type()) && !"on_hurt_thorns".equals(eff.type())) {
                    continue;
                }
                if (eff.selfHpBelowRatio() > 0.0 && selfHpRatio > eff.selfHpBelowRatio()) continue;

                String cdKey = traitId + "#" + i;
                if (!isOffCooldown(rt, cdKey, now)) continue;
                double chance = eff.pickChance(tier);
                if (chance < 1.0 && pet.getRandom().nextDouble() >= chance) continue;

                boolean triggered = false;
                if ("on_hurt_mob_effect".equals(eff.type())) {
                    LivingEntity recipient = "attacker".equals(eff.target()) ? attacker : pet;
                    if (recipient != null && recipient.isAlive()) {
                        triggered = applyMobEffect(recipient, pet, eff.effect(), eff.pickDurationTicks(tier),
                                eff.pickAmplifier(tier), eff.ambient(), eff.showParticles());
                    }
                } else if ("on_hurt_thorns".equals(eff.type())) {
                    if (attacker != null && attacker.isAlive() && !attacker.isRemoved()) {
                        double dmg = eff.pickAmount(tier, 0.0) + incomingDamage * eff.pickReflectRatio(tier);
                        if (eff.setFireSeconds() > 0) {
                            attacker.igniteForSeconds(eff.setFireSeconds());
                            triggered = true;
                        }
                        if (dmg > 1.0e-5) {
                            float ignore = (float) Math.max(0.0, Math.min(1.0, eff.armorIgnoreRatio()));
                            TraitProcDamageUtil.dealTraitProcDamage(pet, attacker, (float) dmg, ignore);
                            triggered = true;
                        }
                    }
                }

                if (triggered) {
                    setCooldown(rt, cdKey, now, eff.pickCooldownSeconds(tier));
                }
            }
        }
    }

    public static String buildAutoMetric(PetTraitDefinition def, int tier) {
        if (def == null) return "";
        String explicit = def.metricLabelForTier(tier);
        if (!explicit.isEmpty()) return explicit;
        if (def.effects().isEmpty()) return "";

        PetTraitDefinition.TraitEffect eff = def.effects().get(0);
        return switch (eff.type()) {
            case "attribute_modifier" -> {
                double amt = eff.pickAmount(tier, 0.0);
                if ("multiply_base".equals(eff.operation()) || "multiply_total".equals(eff.operation())) {
                    yield (amt >= 0 ? "+" : "") + Math.round(amt * 100.0) + "%";
                }
                yield (amt >= 0 ? "+" : "") + fmt(amt);
            }
            case "on_attack_damage_multiplier" -> "+" + Math.round(eff.pickAmount(tier, 0.0) * 100.0) + "%";
            case "on_hurt_damage_reduction" -> "-" + Math.round(eff.pickAmount(tier, 0.0) * 100.0) + "%";
            case "on_attack_bonus_damage" -> {
                double flat = eff.pickAmount(tier, 0.0);
                double atkR = eff.pickAttackRatio(tier);
                if (atkR > 0.0) yield "+" + Math.round(atkR * 100.0) + "%";
                yield "+" + fmt(flat);
            }
            case "on_hurt_thorns" -> {
                double ref = eff.pickReflectRatio(tier);
                if (ref > 0.0) yield Math.round(ref * 100.0) + "%";
                yield fmt(eff.pickAmount(tier, 0.0));
            }
            case "periodic_heal" -> {
                double ratio = eff.pickMaxHpRatio(tier);
                if (ratio > 0.0) yield "+" + fmt(ratio * 100.0) + "%";
                yield "+" + fmt(eff.pickAmount(tier, 0.0));
            }
            case "passive_mob_effect", "on_attack_mob_effect", "on_hurt_mob_effect" ->
                    "Lv." + (eff.pickAmplifier(tier) + 1);
            default -> "";
        };
    }

    private static boolean applyMobEffect(LivingEntity target, @Nullable LivingEntity sourceEntity, String effectId,
                                          int durationTicks, int amplifier, boolean ambient, boolean showParticles) {
        if (effectId == null || effectId.isEmpty()) return false;
        ResourceLocation rl = ResourceLocation.tryParse(effectId);
        if (rl == null) return false;
        Holder<MobEffect> holder = BuiltInRegistries.MOB_EFFECT.getHolder(rl).orElse(null);
        if (holder == null) return false;
        return target.addEffect(new MobEffectInstance(holder, durationTicks, Math.max(0, amplifier), ambient, showParticles), sourceEntity);
    }

    private static AttributeModifier.Operation parseOperation(String op) {
        if ("multiply_base".equalsIgnoreCase(op) || "add_multiplied_base".equalsIgnoreCase(op)) {
            return AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
        }
        if ("multiply_total".equalsIgnoreCase(op) || "add_multiplied_total".equalsIgnoreCase(op)) {
            return AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
        }
        return AttributeModifier.Operation.ADD_VALUE;
    }

    private static boolean isOffCooldown(PetTraitData.RuntimeState rt, String key, long now) {
        Long ready = rt.customEffectReadyTick.get(key);
        return ready == null || now >= ready;
    }

    private static void setCooldown(PetTraitData.RuntimeState rt, String key, long now, double cdSeconds) {
        if (cdSeconds > 0.0) {
            rt.customEffectReadyTick.put(key, now + Math.max(1L, Math.round(cdSeconds * 20.0)));
        }
    }

    private static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 1.0e-5) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
