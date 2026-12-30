package com.whidte.trulybattlebuddiesforever;

import com.mojang.logging.LogUtils;
import com.whidte.trulybattlebuddiesforever.client.ClientTraitCache;
import com.whidte.trulybattlebuddiesforever.combat.PetAttackEventHandler;
import com.whidte.trulybattlebuddiesforever.combat.PetCombatTickHandler;
import com.whidte.trulybattlebuddiesforever.combat.PetEffectSourceTracker;
import com.whidte.trulybattlebuddiesforever.combat.PetHurtEventHandler;
import com.whidte.trulybattlebuddiesforever.combat.SquadScannerService;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetRuntimeCache;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.network.NetworkHandler;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import com.whidte.trulybattlebuddiesforever.training.PetAttributeModifierApplier;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import com.whidte.trulybestfriends.api.PetClientNbtBuildEvent;
import com.whidte.trulybestfriends.api.PetRegisteredEvent;
import com.whidte.trulybestfriends.api.PetRestoredEvent;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import com.whidte.trulybestfriends.network.PetDeathState;
import com.whidte.trulybestfriends.network.PetIOUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import javax.annotation.Nullable;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.ArmorHurtEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Mod(TrulyBattleBuddiesForever.MOD_ID)
public class TrulyBattleBuddiesForever {
    public static final String MOD_ID = "trulybattlebuddiesforever";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static final Map<UUID, Float> PRE_HURT_ABSORPTION = new ConcurrentHashMap<>();
    private static final Map<UUID, Float> PRE_HURT_HEALTH = new ConcurrentHashMap<>();
    private static final Map<UUID, Float> PRE_TARGET_HEALTH = new ConcurrentHashMap<>();

    public TrulyBattleBuddiesForever(IEventBus modEventBus) {
        TraitConfigManager.init(FMLPaths.CONFIGDIR.get());
        modEventBus.addListener(NetworkHandler::register);
        NeoForge.EVENT_BUS.register(this);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientTraitCache.registerClientExtensions();
        }
    }

    public static ResourceLocation rl(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    @SubscribeEvent
    public void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener(new PetTraitManager());
    }

    @SubscribeEvent
    public void onServerAboutToStart(ServerAboutToStartEvent event) {
        PetTraitManager.reloadFromResourceManager(event.getServer().getResourceManager());
    }

    @SubscribeEvent
    public void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() != null) {
            NetworkHandler.sendRegistryToPlayer(event.getPlayer());
        } else {
            SquadScannerService.resyncAllLoadedPets(event.getPlayerList().getServer());
            for (ServerPlayer player : event.getPlayerList().getPlayers()) {
                NetworkHandler.sendRegistryToPlayer(player);
            }
        }
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            PetStatCapService.seedOwnerHighWaterMarks(player.getServer(), player.getUUID());
            NetworkHandler.sendRegistryToPlayer(player);
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        PetTraitManager.clear();
        PetRuntimeCache.clear();
        PetEffectSourceTracker.clear();
        PRE_HURT_ABSORPTION.clear();
        PRE_HURT_HEALTH.clear();
        PRE_TARGET_HEALTH.clear();
    }

    @SubscribeEvent
    public void onMobEffectAdded(MobEffectEvent.Added event) {
        LivingEntity target = event.getEntity();
        if (target == null || target.level().isClientSide()) return;
        if (event.getEffectInstance() != null) {
            PetEffectSourceTracker.onEffectAdded(
                    target, event.getEffectInstance().getEffect().value(), event.getEffectSource());
        }
    }

    @SubscribeEvent
    public void onMobEffectExpired(MobEffectEvent.Expired event) {
        LivingEntity target = event.getEntity();
        if (target == null || target.level().isClientSide()) return;
        if (event.getEffectInstance() != null) {
            PetEffectSourceTracker.onEffectRemoved(
                    target, event.getEffectInstance().getEffect().value());
        }
    }

    @SubscribeEvent
    public void onMobEffectRemoved(MobEffectEvent.Remove event) {
        LivingEntity target = event.getEntity();
        if (target == null || target.level().isClientSide()) return;
        if (event.getEffect() != null) {
            PetEffectSourceTracker.onEffectRemoved(target, event.getEffect().value());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLivingDeath(LivingDeathEvent event) {
        LivingEntity target = event.getEntity();
        if (target == null || target.level().isClientSide()) return;
        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null)
                && PetHurtEventHandler.tryTriggerThouShaltNotDie(target, event.getSource())) {
            event.setCanceled(true);
            return;
        }
        PetEffectSourceTracker.onTargetRemovedOrDied(target.getUUID());
        PRE_TARGET_HEALTH.remove(target.getUUID());
        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null)) {
            PetTraitData data = PetRuntimeCache.readData(target);
            if (data.lastRegenGameTick >= 0L) {
                data.lastRegenGameTick = -1L;
                PetRuntimeCache.writeData(target, data);
            }
        }
    }

    @SubscribeEvent
    public void onPetRegistered(PetRegisteredEvent event) {
        if (event.getLevel().getServer() == null) return;
        boolean raised = PetStatCapService.recordPetBaseStats(
                event.getLevel().getServer(), event.getOwnerUuid(), event.getEntity(), event.getSnapshot());
        if (raised) {
            ServerPlayer owner = event.getLevel().getServer().getPlayerList().getPlayer(event.getOwnerUuid());
            if (owner != null) {
                NetworkHandler.sendRegistryToPlayer(owner);
            }
        }
    }

    @SubscribeEvent
    public void onPetRestored(PetRestoredEvent event) {
        LivingEntity pet = event.getEntity();
        syncPetFromNewerSnapshotAndApply(event.getLevel(), event.getOwnerUuid(), pet);
        PetTraitData data = PetRuntimeCache.readData(pet);
        if (!PetStatCapService.isEntityBlacklisted(pet, null)) {
            int regenTier = data.getEquippedTier(MOD_ID + ":absorption_shield");
            if (regenTier > 0) {
                long now = event.getLevel().getServer().overworld().getGameTime();
                if (event.getReason() == PetRestoredEvent.RestoreReason.REVIVE) {
                    data.lastRegenGameTick = now;
                    PetRuntimeCache.writeData(pet, data);
                } else if (pet.isAlive()) {
                    if (data.lastRegenGameTick < 0L || data.lastRegenGameTick > now) {
                        data.lastRegenGameTick = now;
                        PetRuntimeCache.writeData(pet, data);
                    } else {
                        TraitMath.OfflineRegenResult regen = TraitMath.computeElapsedRegen(
                                TraitConfigManager.get(), regenTier, pet.getMaxHealth(),
                                data.lastRegenGameTick, now);
                        if (regen.pulses() > 0L) {
                            if (regen.healAmount() > 1.0e-5 && pet.getHealth() < pet.getMaxHealth()) {
                                pet.heal((float) regen.healAmount());
                            }
                            data.lastRegenGameTick = regen.nextPulseGameTick();
                            PetRuntimeCache.writeData(pet, data);
                        }
                    }
                }
            }
            int saveTier = data.getEquippedTier(MOD_ID + ":thou_shalt_not_die");
            if (saveTier > 0 && pet.isAlive()) {
                long nowDayTime = event.getLevel().getServer().overworld().getDayTime();
                TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                        TraitConfigManager.get(), saveTier, data.deathSaveCharges, data.deathSaveAccumTicks,
                        data.deathSaveLastDayTime, nowDayTime);
                if (upd.changed()) {
                    data.deathSaveCharges = upd.charges();
                    data.deathSaveAccumTicks = upd.accumTicks();
                    data.deathSaveLastDayTime = upd.lastDayTime();
                    PetRuntimeCache.writeData(pet, data);
                }
            }
        }
    }

    @SubscribeEvent
    public void onPetClientNbtBuild(PetClientNbtBuildEvent event) {
        CompoundTag src = event.getSourceSnapshot();
        CompoundTag client = event.getClientNbt();
        if (src.contains(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY)) {
            CompoundTag persistent = src.getCompound(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY);
            if (persistent.contains(PetTraitData.ROOT_TAG)) {
                CompoundTag traitTag = persistent.getCompound(PetTraitData.ROOT_TAG);
                client.put(PetTraitData.ROOT_TAG, traitTag.copy());

                var server = event.getViewer() != null ? event.getViewer().getServer() : null;
                if (server != null && !PetStatCapService.isEntityBlacklisted(null, src)) {
                    PetTraitData data = PetTraitData.load(traitTag);
                    boolean offlineOrRecalled = src.getBoolean("Recalled")
                            || TrulyBestFriendsApi.findLoadedPet(server, event.getPetUuid()) == null;
                    if (offlineOrRecalled) {
                        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(src, client, data);
                    }
                    if (!PetDeathState.isDeadSnapshot(src)) {
                        int saveTier = data.getEquippedTier(MOD_ID + ":thou_shalt_not_die");
                        if (saveTier > 0) {
                            long nowDayTime = server.overworld().getDayTime();
                            TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                                    TraitConfigManager.get(), saveTier, data.deathSaveCharges, data.deathSaveAccumTicks,
                                    data.deathSaveLastDayTime, nowDayTime);
                            if (upd.changed()) {
                                CompoundTag clientTraitTag = traitTag.copy();
                                clientTraitTag.putInt("DeathSaveCharges", upd.charges());
                                clientTraitTag.putLong("DeathSaveAccumTicks", upd.accumTicks());
                                clientTraitTag.putLong("DeathSaveLastDayTime", upd.lastDayTime());
                                client.put(PetTraitData.ROOT_TAG, clientTraitTag);
                            }
                        }
                        if (offlineOrRecalled) {
                            int regenTier = data.getEquippedTier(MOD_ID + ":absorption_shield");
                            if (regenTier > 0 && data.lastRegenGameTick >= 0L) {
                                float curHp = PetIOUtil.healthFrom(client);
                                float maxHp = Math.max(curHp, PetIOUtil.maxHealthFrom(client));
                                if (curHp > 0.0F && curHp < maxHp) {
                                    long now = server.overworld().getGameTime();
                                    TraitMath.OfflineRegenResult regen = TraitMath.computeElapsedRegen(
                                            TraitConfigManager.get(), regenTier, maxHp,
                                            data.lastRegenGameTick, now);
                                    if (regen.healAmount() > 1.0e-5) {
                                        client.putFloat("Health", Math.min(maxHp, curHp + (float) regen.healAmount()));
                                        if (maxHp > 0.0F) {
                                            client.putFloat("MaxHealth", maxHp);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (!PRE_TARGET_HEALTH.isEmpty()) PRE_TARGET_HEALTH.clear();
        if (!PRE_HURT_ABSORPTION.isEmpty()) PRE_HURT_ABSORPTION.clear();
        if (!PRE_HURT_HEALTH.isEmpty()) PRE_HURT_HEALTH.clear();
        if (server.getTickCount() % 200 == 0) {
            PetEffectSourceTracker.pruneStaleRecentAttacks(server.overworld().getGameTime());
        }
        if (server.getTickCount() % 20 == 0) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (PetStatCapService.recordPlayerTotalStats(server, player)) {
                    NetworkHandler.sendRegistryToPlayer(player);
                }
            }
        }
    }

    @SubscribeEvent
    public void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        if (event.getEntity() instanceof LivingEntity living) {
            UUID id = living.getUUID();
            PetEffectSourceTracker.onTargetRemovedOrDied(id);
            PRE_TARGET_HEALTH.remove(id);
            PRE_HURT_ABSORPTION.remove(id);
            PRE_HURT_HEALTH.remove(id);
        }
    }

    private static void syncPetFromNewerSnapshotAndApply(ServerLevel level, UUID ownerUuid, LivingEntity pet) {
        if (level == null || level.getServer() == null || ownerUuid == null || pet == null) return;
        var snapshotOpt = TrulyBestFriendsApi.readPetSnapshot(level.getServer(), ownerUuid, pet.getUUID());
        if (snapshotOpt.isEmpty() && !TrulyBestFriendsApi.isTrackedOwnedPet(pet, ownerUuid)) return;

        PetTraitData liveData = PetRuntimeCache.readData(pet);
        if (snapshotOpt.isPresent()) {
            CompoundTag snap = snapshotOpt.get();
            if (PetDeathState.isDeadSnapshot(snap)) return;
            if (snap.contains(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY)) {
                CompoundTag persistent = snap.getCompound(TrulyBestFriendsApi.ENTITY_PERSISTENT_DATA_KEY);
                if (persistent.contains(PetTraitData.ROOT_TAG)) {
                    PetTraitData snapData = PetTraitData.load(persistent.getCompound(PetTraitData.ROOT_TAG));
                    if (liveData.mergeFromNewerSnapshot(snapData)) {
                        PetRuntimeCache.writeData(pet, liveData);
                    }
                }
            }
        }
        PetAttributeModifierApplier.syncAllWithOfflineHealthGain(
                pet, liveData, PetRuntimeCache.get(pet.getUUID()));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()
                || !(event.getLevel() instanceof ServerLevel level)
                || level.getServer() == null) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity pet)) return;
        if (pet.isRemoved() || !pet.isAlive()) return;
        UUID ownerUuid = TrulyBestFriendsApi.getPetOwnerUuid(pet);
        if (ownerUuid == null) return;
        syncPetFromNewerSnapshotAndApply(level, ownerUuid, pet);
    }

    @SubscribeEvent
    public void onEntityTick(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity living
                && living.level() instanceof ServerLevel level
                && TrulyBestFriendsApi.isTrackedOwnedPet(living, null)) {
            PetCombatTickHandler.tickPet(living, level);
        }
    }

    @SubscribeEvent
    public void onArmorHurt(ArmorHurtEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide()) return;
        if (TrulyBestFriendsApi.isTrackedOwnedPet(entity, null)) {
            float absorbed = 0.0f;
            for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
                if (slot.isArmor() && event.getArmorItemStack(slot).is(net.minecraft.world.item.Items.WOLF_ARMOR)) {
                    absorbed += event.getNewDamage(slot);
                }
            }
            if (absorbed > 0.0f) {
                PetHurtEventHandler.recordWolfArmorAbsorbed(entity, absorbed);
            }
        }
    }

    @Nullable
    private static LivingEntity resolveAttackingPet(LivingEntity target, DamageSource source) {
        if (source == null) return null;
        if (source.getEntity() instanceof LivingEntity attacker
                && TrulyBestFriendsApi.isTrackedOwnedPet(attacker, null)) {
            return attacker;
        }
        if (source.getEntity() == null) {
            return PetEffectSourceTracker.resolveActiveDotPet(target);
        }
        return null;
    }

    @SubscribeEvent
    public void onLivingFall(LivingFallEvent event) {
        LivingEntity target = event.getEntity();
        if (target == null || target.level().isClientSide()) return;
        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null)
                && PetHurtEventHandler.isFallDamageImmune(target)) {
            event.setDamageMultiplier(0.0f);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;
        if (event.getSource() != null
                && event.getSource().is(DamageTypeTags.IS_FALL)
                && TrulyBestFriendsApi.isTrackedOwnedPet(target, null)
                && PetHurtEventHandler.isFallDamageImmune(target)) {
            event.setCanceled(true);
            return;
        }
        LivingEntity attacker = resolveAttackingPet(target, event.getSource());
        if (attacker != null) {
            PetAttackEventHandler.handleIncomingAttack(attacker, target);
        }
    }

    @SubscribeEvent
    public void onDamagePreAttack(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;

        LivingEntity attacker = resolveAttackingPet(target, event.getSource());
        if (attacker != null) {
            PRE_TARGET_HEALTH.put(target.getUUID(), target.getHealth());
            float damage = PetAttackEventHandler.handlePreMitigationDamage(
                    attacker, target, event.getSource(), event.getNewDamage());
            event.setNewDamage(damage);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDamagePreDefend(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;

        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null)) {
            PRE_HURT_ABSORPTION.put(target.getUUID(), target.getAbsorptionAmount());
            PRE_HURT_HEALTH.put(target.getUUID(), target.getHealth());
            float damage = PetHurtEventHandler.handlePreAbsorption(
                    target, event.getSource(), event.getNewDamage());
            event.setNewDamage(damage);
        }
    }

    @SubscribeEvent
    public void onDamagePost(LivingDamageEvent.Post event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;

        if (TrulyBestFriendsApi.isTrackedOwnedPet(target, null)) {
            Float absBefore = PRE_HURT_ABSORPTION.remove(target.getUUID());
            Float hpBefore = PRE_HURT_HEALTH.remove(target.getUUID());
            if (!target.isRemoved()) {
                float hpLost = hpBefore != null ? Math.max(0.0f, hpBefore - target.getHealth()) : event.getNewDamage();
                PetHurtEventHandler.handlePostHurt(target, event.getSource(),
                        absBefore != null ? absBefore : 0.0f,
                        target.getAbsorptionAmount(),
                        hpLost);
            }
        }

        LivingEntity attacker = resolveAttackingPet(target, event.getSource());
        if (attacker != null) {
            Float preHp = PRE_TARGET_HEALTH.remove(target.getUUID());
            PetAttackEventHandler.handlePostAttack(attacker, target, event.getSource(),
                    event.getNewDamage(), preHp != null ? preHp : target.getHealth() + event.getNewDamage());
        }
    }
}
