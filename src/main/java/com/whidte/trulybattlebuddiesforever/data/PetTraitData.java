package com.whidte.trulybattlebuddiesforever.data;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.damagesource.DamageType;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-pet trait & attribute training state stored under Entity PersistentData key {@code TBBF_PetTraits}.
 * Runtime combat state (stacks, active recording, squad scaling) is held in {@link RuntimeState}.
 */
public final class PetTraitData {
    public static final String ROOT_TAG = "TBBF_PetTraits";

    public enum CounterState { IDLE, CHARGING, COOLDOWN }

    // ---- Persisted fields ----
    public final Map<String, Integer> trainedSteps = new LinkedHashMap<>();
    public final Map<String, Double> trainedBonus = new LinkedHashMap<>();
    public final Map<String, Integer> unlockedTiers = new LinkedHashMap<>();
    public final Map<String, String> equippedTraits = new LinkedHashMap<>();
    public final Map<String, String> appliedCustomAttributes = new LinkedHashMap<>();
    public long mutationSeq;

    public int toughnessShieldBreakCooldownTicks;
    public double toughnessShieldDamageTaken;
    public double toughnessShieldApplied;
    public long lastRegenGameTick = -1L;
    public int counterCooldownTicks;
    public int detonationCooldownTicks;
    public int cdrIcdTicks;
    public int currentRings = 9;
    public int ringRegenTicks;
    public double ringDamageAccum;
    public int deathSaveCharges = -1;
    public long deathSaveAccumTicks = 0L;
    public long deathSaveLastDayTime = -1L;
    public long lastCombatGameTick = -10000L;
    public long lastSwitchGameTick = -10000L;

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        CompoundTag stepsTag = new CompoundTag();
        for (var e : trainedSteps.entrySet()) {
            if (e.getValue() > 0) stepsTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("TrainedSteps", stepsTag);

        CompoundTag bonusTag = new CompoundTag();
        for (var e : trainedBonus.entrySet()) {
            if (e.getValue() > 0.0) bonusTag.putDouble(e.getKey(), e.getValue());
        }
        tag.put("TrainedBonus", bonusTag);

        CompoundTag tiersTag = new CompoundTag();
        for (var e : unlockedTiers.entrySet()) {
            if (e.getValue() > 0) tiersTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("UnlockedTiers", tiersTag);

        CompoundTag equipTag = new CompoundTag();
        for (var e : equippedTraits.entrySet()) {
            if (e.getValue() != null && !e.getValue().isEmpty()) {
                equipTag.putString(e.getKey(), e.getValue());
            }
        }
        tag.put("EquippedTraits", equipTag);

        if (!appliedCustomAttributes.isEmpty()) {
            CompoundTag customAttrTag = new CompoundTag();
            for (var e : appliedCustomAttributes.entrySet()) {
                if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null && !e.getValue().isEmpty()) {
                    customAttrTag.putString(e.getKey(), e.getValue());
                }
            }
            if (!customAttrTag.isEmpty()) {
                tag.put("AppliedCustomAttrs", customAttrTag);
            }
        }
        if (mutationSeq > 0L) {
            tag.putLong("MutationSeq", mutationSeq);
        }

        tag.putInt("ToughnessShieldBreakCd", toughnessShieldBreakCooldownTicks);
        tag.putDouble("ToughnessShieldDmg", toughnessShieldDamageTaken);
        tag.putDouble("ToughnessShieldApplied", toughnessShieldApplied);
        tag.putLong("LastRegenTick", lastRegenGameTick);
        tag.putInt("CounterCd", counterCooldownTicks);
        tag.putInt("DetonationCd", detonationCooldownTicks);
        tag.putInt("CdrIcd", cdrIcdTicks);
        tag.putInt("CurrentRings", currentRings);
        tag.putInt("RingRegenTicks", ringRegenTicks);
        tag.putDouble("RingDamageAccum", ringDamageAccum);
        tag.putInt("DeathSaveCharges", deathSaveCharges);
        tag.putLong("DeathSaveAccumTicks", deathSaveAccumTicks);
        tag.putLong("DeathSaveLastDayTime", deathSaveLastDayTime);
        tag.putLong("LastCombatTick", lastCombatGameTick);
        tag.putLong("LastSwitchTick", lastSwitchGameTick);
        return tag;
    }

    public static PetTraitData load(@Nullable CompoundTag tag) {
        PetTraitData data = new PetTraitData();
        if (tag == null || tag.isEmpty()) return data;

        CompoundTag stepsTag = tag.getCompound("TrainedSteps");
        for (String key : stepsTag.getAllKeys()) {
            data.trainedSteps.put(key, stepsTag.getInt(key));
        }

        CompoundTag bonusTag = tag.getCompound("TrainedBonus");
        for (String key : bonusTag.getAllKeys()) {
            data.trainedBonus.put(key, bonusTag.getDouble(key));
        }

        CompoundTag tiersTag = tag.getCompound("UnlockedTiers");
        for (String key : tiersTag.getAllKeys()) {
            data.unlockedTiers.put(key, tiersTag.getInt(key));
        }

        CompoundTag equipTag = tag.getCompound("EquippedTraits");
        for (String key : equipTag.getAllKeys()) {
            String val = equipTag.getString(key);
            if (!val.isEmpty()) data.equippedTraits.put(key, val);
        }

        if (tag.contains("AppliedCustomAttrs")) {
            CompoundTag customAttrTag = tag.getCompound("AppliedCustomAttrs");
            for (String key : customAttrTag.getAllKeys()) {
                String val = customAttrTag.getString(key);
                if (!val.isEmpty()) data.appliedCustomAttributes.put(key, val);
            }
        }
        if (tag.contains("MutationSeq")) {
            data.mutationSeq = Math.max(0L, tag.getLong("MutationSeq"));
        }

        data.toughnessShieldBreakCooldownTicks = Math.max(0, tag.getInt("ToughnessShieldBreakCd"));
        data.toughnessShieldDamageTaken = Math.max(0.0, tag.getDouble("ToughnessShieldDmg"));
        data.toughnessShieldApplied = Math.max(0.0, tag.getDouble("ToughnessShieldApplied"));
        if (tag.contains("LastRegenTick")) data.lastRegenGameTick = tag.getLong("LastRegenTick");
        data.counterCooldownTicks = Math.max(0, tag.getInt("CounterCd"));
        data.detonationCooldownTicks = Math.max(0, tag.getInt("DetonationCd"));
        data.cdrIcdTicks = Math.max(0, tag.getInt("CdrIcd"));
        data.currentRings = tag.contains("CurrentRings") ? Math.max(0, tag.getInt("CurrentRings")) : 9;
        data.ringRegenTicks = Math.max(0, tag.getInt("RingRegenTicks"));
        data.ringDamageAccum = Math.max(0.0, tag.getDouble("RingDamageAccum"));
        if (tag.contains("DeathSaveCharges")) data.deathSaveCharges = tag.getInt("DeathSaveCharges");
        data.deathSaveAccumTicks = Math.max(0L, tag.getLong("DeathSaveAccumTicks"));
        if (tag.contains("DeathSaveLastDayTime")) data.deathSaveLastDayTime = tag.getLong("DeathSaveLastDayTime");
        if (tag.contains("LastCombatTick")) data.lastCombatGameTick = tag.getLong("LastCombatTick");
        if (tag.contains("LastSwitchTick")) data.lastSwitchGameTick = tag.getLong("LastSwitchTick");
        return data;
    }

    public int getTrainedSteps(String attrId) {
        return trainedSteps.getOrDefault(attrId, 0);
    }

    public double getTrainedBonus(String attrId) {
        return trainedBonus.getOrDefault(attrId, 0.0);
    }

    public int getUnlockedTier(String traitId) {
        return unlockedTiers.getOrDefault(traitId, 0);
    }

    @Nullable
    public String getEquippedTrait(String category) {
        return equippedTraits.get(category);
    }

    public boolean isTraitEquipped(String traitId) {
        return equippedTraits.containsValue(traitId);
    }

    public int getEquippedTier(String traitId) {
        if (traitId == null || traitId.isEmpty()) return 0;
        if (isTraitEquipped(traitId)) {
            if (!PetTraitManager.isTraitActive(traitId)) return 0;
            return getUnlockedTier(traitId);
        }
        for (String eqId : equippedTraits.values()) {
            if (eqId == null || eqId.isEmpty()) continue;
            PetTraitDefinition def = PetTraitManager.get(eqId);
            if (def != null && traitId.equals(def.effectType())) {
                return getUnlockedTier(eqId);
            }
        }
        return 0;
    }

    public boolean mergeFromNewerSnapshot(@Nullable PetTraitData snapshot) {
        if (snapshot == null || snapshot.mutationSeq <= this.mutationSeq) {
            return false;
        }
        this.trainedSteps.clear();
        this.trainedSteps.putAll(snapshot.trainedSteps);
        this.trainedBonus.clear();
        this.trainedBonus.putAll(snapshot.trainedBonus);
        this.unlockedTiers.clear();
        this.unlockedTiers.putAll(snapshot.unlockedTiers);
        this.equippedTraits.clear();
        this.equippedTraits.putAll(snapshot.equippedTraits);
        this.appliedCustomAttributes.putAll(snapshot.appliedCustomAttributes);
        this.lastRegenGameTick = snapshot.lastRegenGameTick;
        this.lastSwitchGameTick = snapshot.lastSwitchGameTick;
        this.deathSaveCharges = snapshot.deathSaveCharges;
        this.deathSaveAccumTicks = snapshot.deathSaveAccumTicks;
        this.deathSaveLastDayTime = snapshot.deathSaveLastDayTime;
        this.mutationSeq = snapshot.mutationSeq;
        return true;
    }

    public Map<String, Integer> computeCategoryWeights(TraitConfig config) {
        Map<String, Integer> weights = new LinkedHashMap<>();
        for (String cat : config.system.default_categories) {
            weights.put(cat, 0);
        }
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            int steps = getTrainedSteps(attr.attribute);
            if (steps <= 0 || attr.category_weights == null) continue;
            for (var w : attr.category_weights.entrySet()) {
                weights.merge(w.getKey(), steps * w.getValue(), Integer::sum);
            }
        }
        var unlockNodes = config.attribute_training.category_unlock_nodes;
        for (var entry : weights.entrySet()) {
            int cap = unlockNodes.maxWeight(entry.getKey());
            if (entry.getValue() > cap) {
                entry.setValue(cap);
            }
        }
        return weights;
    }

    public int getCategoryWeight(String category, TraitConfig config) {
        return computeCategoryWeights(config).getOrDefault(category, 0);
    }

    public boolean isInCombat(long gameTick, TraitConfig config) {
        long lockTicks = Math.max(0L, Math.round(config.system.combat_lock_seconds * 20.0));
        return gameTick - lastCombatGameTick < lockTicks;
    }

    public boolean isOutOfCombatFor(long gameTick, @Nullable RuntimeState runtime, double seconds) {
        int neededTicks = Math.max(0, (int) Math.round(seconds * 20.0));
        if (neededTicks == 0) return true;
        if (runtime != null && runtime.ticksSinceLastHurt < neededTicks) {
            return false;
        }
        long sinceCombat = lastCombatGameTick > gameTick ? neededTicks : (gameTick - lastCombatGameTick);
        return sinceCombat >= neededTicks;
    }

    public void tickBackgroundCooldowns() {
        if (toughnessShieldBreakCooldownTicks > 0) toughnessShieldBreakCooldownTicks--;
        if (counterCooldownTicks > 0) counterCooldownTicks--;
        if (detonationCooldownTicks > 0) detonationCooldownTicks--;
        if (cdrIcdTicks > 0) cdrIcdTicks--;
    }

    /**
     * Checks whether a trait ID matches a built-in effect suffix either by ID or by its datapack effectType.
     */
    public static boolean matchesEffect(@Nullable String traitId, String suffix) {
        if (traitId == null || traitId.isEmpty() || suffix == null || suffix.isEmpty()) return false;
        if (traitId.endsWith(suffix)) return true;
        PetTraitDefinition def = PetTraitManager.get(traitId);
        return def != null && def.effectType().endsWith(suffix);
    }

    /**
     * Anti-exploit switch logic: switching out cancels active charging/recording without refunding cooldowns,
     * preserves all cooldown timers and remaining nine-linked rings count.
     */
    public void onUnequipTrait(String traitId, @Nullable RuntimeState runtime) {
        if (matchesEffect(traitId, ":nine_linked_rings")) {
            ringDamageAccum = 0.0;
            return;
        }
        if (runtime == null) return;
        if (matchesEffect(traitId, ":auto_defensive_counter")) {
            runtime.accumulatedCharge = 0.0;
            runtime.hitCount = 0;
            runtime.attackerStack.clear();
            runtime.counterTicks = 0;
            runtime.counterState = counterCooldownTicks > 0 ? CounterState.COOLDOWN : CounterState.IDLE;
        } else if (matchesEffect(traitId, ":lifesteal")) {
            runtime.pendingLifestealHeal = 0.0;
        } else if (matchesEffect(traitId, ":armor_to_toughness")) {
            runtime.toughnessShieldRegenTicks = 0;
        }
    }

    public void onEquipTrait(String traitId, @Nullable RuntimeState runtime) {
        if (runtime == null) return;
        if (matchesEffect(traitId, ":auto_defensive_counter")) {
            runtime.counterState = counterCooldownTicks > 0 ? CounterState.COOLDOWN : CounterState.IDLE;
            runtime.counterTicks = 0;
            runtime.accumulatedCharge = 0.0;
            runtime.hitCount = 0;
            runtime.attackerStack.clear();
        }
    }

    public static final class RuntimeState {
        public int ticksSinceLastHurt = 20 * 60;
        public int toughnessShieldRegenTicks;
        public double lastAppliedToughness = Double.NaN;
        public float pendingWolfArmorAbsorbed;
        public double pendingLifestealHeal;

        public CounterState counterState = CounterState.IDLE;
        public int counterTicks;
        public double accumulatedCharge;
        public int hitCount;
        public final Deque<UUID> attackerStack = new ArrayDeque<>();

        public long combatStartGameTick = -1L;

        public record DamageTypeSample(long gameTick, Holder<DamageType> damageType, double amount) {}
        public final Deque<DamageTypeSample> recentDamageSamples = new ArrayDeque<>();
        public final Map<String, Long> customEffectReadyTick = new LinkedHashMap<>();

        public void markCombatActivity(long now, PetTraitData data, TraitConfig config) {
            if (combatStartGameTick < 0L || !data.isInCombat(now, config)) {
                combatStartGameTick = now;
                recentDamageSamples.clear();
            }
            data.lastCombatGameTick = now;
        }

        public void pruneDamageSamples(long now, int windowTicks) {
            while (!recentDamageSamples.isEmpty() && now - recentDamageSamples.peekFirst().gameTick() > windowTicks) {
                recentDamageSamples.pollFirst();
            }
        }

        public void recordDamageSample(long now, @Nullable Holder<DamageType> damageType, double amount, int windowTicks) {
            pruneDamageSamples(now, windowTicks);
            if (damageType == null || amount <= 0.0) return;
            recentDamageSamples.addLast(new DamageTypeSample(now, damageType, amount));
        }

        @Nullable
        public Holder<DamageType> resolveDominantDamageType(long now, int windowTicks) {
            pruneDamageSamples(now, windowTicks);
            if (recentDamageSamples.isEmpty()) return null;
            Map<String, Double> totals = new LinkedHashMap<>();
            Map<String, Holder<DamageType>> holders = new LinkedHashMap<>();
            for (DamageTypeSample sample : recentDamageSamples) {
                String key = sample.damageType().unwrapKey()
                        .map(k -> k.location().toString())
                        .orElseGet(() -> sample.damageType().value().msgId());
                totals.merge(key, sample.amount(), Double::sum);
                holders.putIfAbsent(key, sample.damageType());
            }
            String bestKey = null;
            double bestTotal = 0.0;
            for (var entry : totals.entrySet()) {
                if (entry.getValue() > bestTotal) {
                    bestTotal = entry.getValue();
                    bestKey = entry.getKey();
                }
            }
            return bestKey != null ? holders.get(bestKey) : null;
        }

        public void pushAttacker(UUID uuid) {
            if (uuid == null) return;
            attackerStack.remove(uuid);
            attackerStack.addFirst(uuid);
            while (attackerStack.size() > 16) {
                attackerStack.removeLast();
            }
        }
    }
}
