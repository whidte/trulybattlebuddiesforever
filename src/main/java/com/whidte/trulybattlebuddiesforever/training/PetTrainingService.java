package com.whidte.trulybattlebuddiesforever.training;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public final class PetTrainingService {
    public record ActionResult(boolean success, String feedbackKey, @Nullable PetTraitData data) {}

    private PetTrainingService() {}

    @Nullable
    public static UUID resolveOwnerForAction(ServerPlayer actor, UUID petUuid) {
        MinecraftServer server = actor.getServer();
        if (server == null || petUuid == null) return null;
        if (TrulyBestFriendsApi.readPetSnapshot(server, actor.getUUID(), petUuid).isPresent()) {
            return actor.getUUID();
        }
        boolean bypassOwner = actor.isCreative() && actor.hasPermissions(2);
        if (bypassOwner) {
            LivingEntity live = TrulyBestFriendsApi.findLoadedPet(server, petUuid);
            if (live != null) {
                UUID owner = TrulyBestFriendsApi.getPetOwnerUuid(live);
                if (owner != null) return owner;
            }
        }
        return null;
    }

    public static ActionResult trainAttribute(ServerPlayer player, UUID petUuid, ResourceLocation attributeId) {
        MinecraftServer server = player.getServer();
        if (server == null || petUuid == null || attributeId == null) {
            return new ActionResult(false, "tbbf.msg.invalid", null);
        }
        TraitConfig config = TraitConfigManager.get();
        if (!config.attribute_training.enabled) {
            return new ActionResult(false, "tbbf.msg.training_disabled", null);
        }
        UUID ownerUuid = resolveOwnerForAction(player, petUuid);
        if (ownerUuid == null) {
            return new ActionResult(false, "tbbf.msg.no_permission", null);
        }
        String attrStr = attributeId.toString();
        TraitConfig.TrainableAttributeConfig attrCfg = findAttrConfig(config, attrStr);
        if (attrCfg == null) {
            return new ActionResult(false, "tbbf.msg.invalid", null);
        }

        LivingEntity live = TrulyBestFriendsApi.findLoadedPet(server, petUuid);
        Optional<CompoundTag> snapshotOpt = TrulyBestFriendsApi.readPetSnapshot(server, ownerUuid, petUuid);
        if (live == null && snapshotOpt.isEmpty()) {
            return new ActionResult(false, "tbbf.msg.pet_not_found", null);
        }
        CompoundTag snapshot = snapshotOpt.orElse(null);
        if (PetStatCapService.isEntityBlacklisted(live, snapshot)) {
            return new ActionResult(false, "tbbf.msg.entity_blacklisted", readCurrentData(live, snapshot));
        }
        if (PetStatCapService.requiresExistingAttribute(attrCfg)
                && !PetStatCapService.hasAttribute(live, snapshot, attrStr)) {
            return new ActionResult(false, "tbbf.msg.invalid", readCurrentData(live, snapshot));
        }

        // Make sure player high-water marks include this pet and the owner's current total stats
        PetStatCapService.recordPetBaseStats(server, ownerUuid, live, snapshot);
        ServerPlayer ownerPlayer = server.getPlayerList().getPlayer(ownerUuid);
        PetStatCapService.recordPlayerTotalStats(server, ownerPlayer != null ? ownerPlayer : player);
        double rawBase = PetStatCapService.readRawBase(live, snapshot, attrStr);
        double effectiveCap = PetStatCapService.getEffectiveCap(server, ownerUuid, attrCfg);

        PetTraitData currentData = readCurrentData(live, snapshot);
        int currentSteps = currentData.getTrainedSteps(attrStr);
        double currentBonus = currentData.getTrainedBonus(attrStr);

        TraitMath.TrainingStepResult stepRes = TraitMath.computeTrainingStep(
                config, attrCfg, rawBase, currentBonus, currentSteps, effectiveCap);
        if (!stepRes.allowed()) {
            return new ActionResult(false, "tbbf.msg.stat_capped", currentData);
        }

        boolean bypassCost = player.isCreative();
        if (!bypassCost) {
            if (ExactXpUtil.getTotalXp(player) < stepRes.xpCost()) {
                return new ActionResult(false, "tbbf.msg.not_enough_xp", currentData);
            }
            if (!ExactXpUtil.consumeXp(player, stepRes.xpCost())) {
                return new ActionResult(false, "tbbf.msg.not_enough_xp", currentData);
            }
        }

        final double delta = stepRes.actualGain();
        final boolean isMaxHealth = "minecraft:generic.max_health".equals(attrStr);
        final PetTraitData[] updatedHolder = new PetTraitData[1];
        boolean ok = TrulyBestFriendsApi.mutatePetPersistentData(
                server, ownerUuid, petUuid,
                persistent -> {
                    PetTraitData data = PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
                    data.trainedSteps.put(attrStr, data.getTrainedSteps(attrStr) + 1);
                    data.trainedBonus.put(attrStr, data.getTrainedBonus(attrStr) + delta);
                    persistent.put(PetTraitData.ROOT_TAG, data.save());
                    updatedHolder[0] = data;
                },
                entity -> {
                    PetTraitData data = PetRuntimeCache.readData(entity);
                    PetAttributeModifierApplier.syncTrainingModifiers(entity, data, isMaxHealth ? delta : 0.0, isMaxHealth);
                    PetAttributeModifierApplier.syncTraitPassiveModifiers(entity, data, PetRuntimeCache.get(entity.getUUID()));
                });
        return new ActionResult(ok, ok ? "" : "tbbf.msg.pet_not_found", updatedHolder[0]);
    }

    public static ActionResult unlockOrUpgradeTrait(ServerPlayer player, UUID petUuid, ResourceLocation traitId) {
        MinecraftServer server = player.getServer();
        if (server == null || petUuid == null || traitId == null) {
            return new ActionResult(false, "tbbf.msg.invalid", null);
        }
        TraitConfig config = TraitConfigManager.get();
        PetTraitDefinition def = PetTraitManager.get(traitId);
        if (def == null) {
            return new ActionResult(false, "tbbf.msg.invalid", null);
        }
        UUID ownerUuid = resolveOwnerForAction(player, petUuid);
        if (ownerUuid == null) {
            return new ActionResult(false, "tbbf.msg.no_permission", null);
        }

        LivingEntity live = TrulyBestFriendsApi.findLoadedPet(server, petUuid);
        CompoundTag snapshot = TrulyBestFriendsApi.readPetSnapshot(server, ownerUuid, petUuid).orElse(null);
        if (live == null && snapshot == null) {
            return new ActionResult(false, "tbbf.msg.pet_not_found", null);
        }
        if (PetStatCapService.isEntityBlacklisted(live, snapshot)) {
            return new ActionResult(false, "tbbf.msg.entity_blacklisted", readCurrentData(live, snapshot));
        }

        PetTraitData currentData = readCurrentData(live, snapshot);
        int currentTier = currentData.getUnlockedTier(def.id());
        int nextTier = currentTier + 1;
        if (nextTier > def.maxTier()) {
            return new ActionResult(false, "", currentData);
        }

        int weight = currentData.getCategoryWeight(def.category(), config);
        int required = config.attribute_training.category_unlock_nodes.requiredWeight(def.category(), nextTier);
        if (weight < required) {
            return new ActionResult(false, "tbbf.msg.weight_locked", currentData);
        }

        boolean bypassCost = player.isCreative();
        var costs = def.costsForTier(nextTier);
        if (!bypassCost && !costs.isEmpty()) {
            // Simulate all cost entries first to guarantee atomic deduction.
            for (PetTraitDefinition.CostEntry entry : costs) {
                Predicate<ItemStack> matcher = buildCostMatcher(entry);
                if (matcher == null || !TrulyBestFriendsApi.hasMatchingItems(player, matcher, entry.count())) {
                    return new ActionResult(false, "tbbf.msg.not_enough_items", currentData);
                }
            }
            for (PetTraitDefinition.CostEntry entry : costs) {
                Predicate<ItemStack> matcher = buildCostMatcher(entry);
                if (matcher != null) {
                    TrulyBestFriendsApi.consumeMatchingItems(player, matcher, entry.count());
                }
            }
        }

        final PetTraitData[] updatedHolder = new PetTraitData[1];
        final long nowDayTime = server.overworld().getDayTime();
        final boolean isDeathSave = def.id().endsWith(":thou_shalt_not_die")
                || def.effectType().endsWith(":thou_shalt_not_die");
        boolean ok = TrulyBestFriendsApi.mutatePetPersistentData(
                server, ownerUuid, petUuid,
                persistent -> {
                    PetTraitData data = PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
                    if (isDeathSave) {
                        int newMax = TraitMath.computeDeathSaveMaxCharges(config, nextTier);
                        if (currentTier == 0) {
                            data.deathSaveCharges = newMax;
                            data.deathSaveAccumTicks = 0L;
                            data.deathSaveLastDayTime = -1L;
                        } else {
                            boolean isEq = data.getEquippedTier(def.id()) > 0
                                    || data.getEquippedTier(com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever.MOD_ID + ":thou_shalt_not_die") > 0;
                            if (isEq) {
                                TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                                        config, currentTier, data.deathSaveCharges, data.deathSaveAccumTicks,
                                        data.deathSaveLastDayTime, nowDayTime);
                                data.deathSaveCharges = upd.charges();
                                data.deathSaveAccumTicks = upd.accumTicks();
                                data.deathSaveLastDayTime = upd.lastDayTime();
                            }
                            int oldMax = TraitMath.computeDeathSaveMaxCharges(config, currentTier);
                            int cur = data.deathSaveCharges < 0 ? oldMax : data.deathSaveCharges;
                            int gain = Math.max(1, newMax - oldMax);
                            data.deathSaveCharges = Math.min(newMax, cur + gain);
                            if (data.deathSaveCharges >= newMax) {
                                data.deathSaveAccumTicks = 0L;
                                data.deathSaveLastDayTime = -1L;
                            } else if (isEq && data.deathSaveLastDayTime < 0L) {
                                data.deathSaveLastDayTime = nowDayTime;
                            }
                        }
                    }
                    data.unlockedTiers.put(def.id(), nextTier);
                    persistent.put(PetTraitData.ROOT_TAG, data.save());
                    updatedHolder[0] = data;
                },
                entity -> PetAttributeModifierApplier.syncAll(entity, PetRuntimeCache.readData(entity),
                        PetRuntimeCache.get(entity.getUUID())));
        return new ActionResult(ok, ok ? "" : "tbbf.msg.pet_not_found", updatedHolder[0]);
    }

    public static ActionResult equipTrait(ServerPlayer player, UUID petUuid, String category,
                                          @Nullable ResourceLocation traitId) {
        MinecraftServer server = player.getServer();
        if (server == null || petUuid == null || category == null || category.isEmpty()) {
            return new ActionResult(false, "tbbf.msg.invalid", null);
        }
        TraitConfig config = TraitConfigManager.get();
        UUID ownerUuid = resolveOwnerForAction(player, petUuid);
        if (ownerUuid == null) {
            return new ActionResult(false, "tbbf.msg.no_permission", null);
        }

        LivingEntity live = TrulyBestFriendsApi.findLoadedPet(server, petUuid);
        CompoundTag snapshot = TrulyBestFriendsApi.readPetSnapshot(server, ownerUuid, petUuid).orElse(null);
        if (live == null && snapshot == null) {
            return new ActionResult(false, "tbbf.msg.pet_not_found", null);
        }
        if (PetStatCapService.isEntityBlacklisted(live, snapshot)) {
            return new ActionResult(false, "tbbf.msg.entity_blacklisted", readCurrentData(live, snapshot));
        }

        PetTraitData currentData = readCurrentData(live, snapshot);
        long gameTick = server.overworld().getGameTime();
        if (!config.system.allow_switch_in_combat) {
            if (currentData.isInCombat(gameTick, config)) {
                return new ActionResult(false, "tbbf.msg.switch_in_combat", currentData);
            }
        } else {
            long switchCd = Math.max(0L, Math.round(config.system.switch_cooldown_seconds * 20.0));
            if (gameTick - currentData.lastSwitchGameTick < switchCd) {
                return new ActionResult(false, "tbbf.msg.switch_cooldown", currentData);
            }
        }

        String targetTraitId = traitId != null ? traitId.toString() : "";
        if (!targetTraitId.isEmpty()) {
            PetTraitDefinition def = PetTraitManager.get(targetTraitId);
            if (def == null || !def.category().equals(category)) {
                return new ActionResult(false, "tbbf.msg.invalid", currentData);
            }
            int unlocked = currentData.getUnlockedTier(targetTraitId);
            if (unlocked <= 0) {
                return new ActionResult(false, "tbbf.msg.trait_locked", currentData);
            }
            int required = config.attribute_training.category_unlock_nodes.requiredWeight(category, 1);
            if (currentData.getCategoryWeight(category, config) < required) {
                return new ActionResult(false, "tbbf.msg.weight_locked", currentData);
            }
        }

        final String oldTraitId = currentData.getEquippedTrait(category);
        final PetTraitData[] updatedHolder = new PetTraitData[1];
        boolean ok = TrulyBestFriendsApi.mutatePetPersistentData(
                server, ownerUuid, petUuid,
                persistent -> {
                    PetTraitData data = PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
                    PetTraitData.RuntimeState rt = live != null ? PetRuntimeCache.get(petUuid) : null;
                    if (oldTraitId != null && !oldTraitId.isEmpty()) {
                        data.onUnequipTrait(oldTraitId, rt);
                    }
                    if (targetTraitId.isEmpty()) {
                        data.equippedTraits.remove(category);
                    } else {
                        data.equippedTraits.put(category, targetTraitId);
                        data.onEquipTrait(targetTraitId, rt);
                    }
                    if (oldTraitId != null && oldTraitId.endsWith(":absorption_shield")
                            && !targetTraitId.endsWith(":absorption_shield")) {
                        data.lastRegenGameTick = -1L;
                    }
                    if (targetTraitId.endsWith(":absorption_shield")) {
                        data.lastRegenGameTick = gameTick;
                    }
                    long nowDayTime = server.overworld().getDayTime();
                    boolean wasDeathSave = isDeathSaveTrait(oldTraitId);
                    boolean nowDeathSave = isDeathSaveTrait(targetTraitId);
                    if (wasDeathSave && !nowDeathSave && oldTraitId != null) {
                        int oldTier = data.getUnlockedTier(oldTraitId);
                        if (oldTier > 0) {
                            TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                                    config, oldTier, data.deathSaveCharges, data.deathSaveAccumTicks,
                                    data.deathSaveLastDayTime, nowDayTime);
                            data.deathSaveCharges = upd.charges();
                            data.deathSaveAccumTicks = upd.accumTicks();
                            data.deathSaveLastDayTime = upd.lastDayTime();
                            int maxC = TraitMath.computeDeathSaveMaxCharges(config, oldTier);
                            if (data.deathSaveCharges < maxC && data.deathSaveLastDayTime >= 0L) {
                                long cd = TraitMath.computeDeathSaveCooldownTicks(config);
                                data.deathSaveAccumTicks = Math.min(cd - 1L,
                                        Math.max(0L, data.deathSaveAccumTicks) + Math.max(0L, nowDayTime - data.deathSaveLastDayTime));
                            }
                            data.deathSaveLastDayTime = -1L;
                        }
                    } else if (nowDeathSave && !wasDeathSave) {
                        int newTier = data.getUnlockedTier(targetTraitId);
                        int maxC = TraitMath.computeDeathSaveMaxCharges(config, newTier);
                        if (data.deathSaveCharges < 0) {
                            data.deathSaveCharges = maxC;
                        }
                        if (data.deathSaveCharges < maxC) {
                            data.deathSaveLastDayTime = nowDayTime;
                        } else {
                            data.deathSaveAccumTicks = 0L;
                            data.deathSaveLastDayTime = -1L;
                        }
                    }
                    data.lastSwitchGameTick = gameTick;
                    persistent.put(PetTraitData.ROOT_TAG, data.save());
                    updatedHolder[0] = data;
                },
                entity -> {
                    PetTraitData data = PetRuntimeCache.readData(entity);
                    PetTraitData.RuntimeState rt = PetRuntimeCache.get(entity.getUUID());
                    if (oldTraitId != null && oldTraitId.endsWith(":armor_to_toughness")
                            && !targetTraitId.endsWith(":armor_to_toughness")) {
                        if (PetAttributeModifierApplier.clearToughnessShield(entity, data, rt)) {
                            PetRuntimeCache.writeData(entity, data);
                        }
                    }
                    if (targetTraitId.endsWith(":armor_to_toughness")
                            && data.isOutOfCombatFor(gameTick, rt, config.armor_to_toughness.out_of_combat_refill_seconds)) {
                        data.toughnessShieldBreakCooldownTicks = 0;
                        data.toughnessShieldDamageTaken = 0.0;
                        PetRuntimeCache.writeData(entity, data);
                    }
                    PetAttributeModifierApplier.syncTraitPassiveModifiers(entity, data, rt);
                });
        return new ActionResult(ok, ok ? "" : "tbbf.msg.pet_not_found", updatedHolder[0]);
    }

    private static boolean isDeathSaveTrait(@Nullable String traitId) {
        if (traitId == null || traitId.isEmpty()) return false;
        if (traitId.endsWith(":thou_shalt_not_die")) return true;
        PetTraitDefinition def = PetTraitManager.get(traitId);
        return def != null && def.effectType().endsWith(":thou_shalt_not_die");
    }

    @Nullable
    public static Predicate<ItemStack> buildCostMatcher(PetTraitDefinition.CostEntry entry) {
        ResourceLocation id = ResourceLocation.tryParse(entry.targetId());
        if (id == null) return null;
        if (entry.isTag()) {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, id);
            return stack -> stack.is(tag);
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) return null;
        return stack -> stack.is(item);
    }

    @Nullable
    private static TraitConfig.TrainableAttributeConfig findAttrConfig(TraitConfig config, String attrId) {
        for (TraitConfig.TrainableAttributeConfig cfg : config.attribute_training.trainable_attributes) {
            if (attrId.equals(cfg.attribute)) return cfg;
        }
        return null;
    }

    public static PetTraitData readCurrentData(@Nullable LivingEntity live, @Nullable CompoundTag snapshot) {
        if (live != null) {
            return PetRuntimeCache.readData(live);
        }
        if (snapshot != null && snapshot.contains(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY)) {
            CompoundTag persistent = snapshot.getCompound(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY);
            return PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
        }
        return new PetTraitData();
    }
}
