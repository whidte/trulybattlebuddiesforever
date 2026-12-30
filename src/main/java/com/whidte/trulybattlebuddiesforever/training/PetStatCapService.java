package com.whidte.trulybattlebuddiesforever.training;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PlayerStatCapSavedData;
import com.whidte.trulybestfriends.api.PetRecord;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class PetStatCapService {
    private PetStatCapService() {}

    @Nullable
    public static Attribute resolveAttribute(String attrId) {
        ResourceLocation rl = ResourceLocation.tryParse(attrId);
        if (rl == null) return null;
        return ForgeRegistries.ATTRIBUTES.getValue(rl);
    }

    @Nullable
    public static String resolveEntityTypeId(@Nullable Entity entity, @Nullable CompoundTag snapshot) {
        if (entity != null) {
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
            if (key != null) return key.toString();
        }
        if (snapshot != null) {
            String typeStr = snapshot.getString("EntityType");
            if (typeStr.isEmpty()) typeStr = snapshot.getString("id");
            if (!typeStr.isEmpty()) return typeStr;
        }
        return null;
    }

    public static boolean isEntityBlacklisted(@Nullable Entity entity, @Nullable CompoundTag snapshot) {
        String typeId = resolveEntityTypeId(entity, snapshot);
        return typeId != null && TraitConfigManager.get().isEntityBlacklisted(typeId);
    }

    public static boolean requiresExistingAttribute(@Nullable TraitConfig.TrainableAttributeConfig cfg) {
        return cfg != null && (cfg.require_existing_attribute || "minecraft:generic.flying_speed".equals(cfg.attribute));
    }

    public static boolean hasAttribute(@Nullable LivingEntity live, @Nullable CompoundTag snapshot, String attrId) {
        if (attrId == null || attrId.isEmpty()) return false;
        if (live != null) {
            Attribute attr = resolveAttribute(attrId);
            return attr != null && live.getAttributes().hasAttribute(attr);
        }
        if (snapshot != null) {
            Double nbtBase = readRawBaseFromNbt(snapshot, attrId);
            if (nbtBase != null && nbtBase > 0.0) return true;
            String typeStr = snapshot.getString("EntityType");
            if (typeStr.isEmpty()) typeStr = snapshot.getString("id");
            if (!typeStr.isEmpty()) {
                ResourceLocation typeId = ResourceLocation.tryParse(typeStr);
                if (typeId != null) {
                    try {
                        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(typeId);
                        if (type != null) {
                            return hasDefaultAttribute(type, attrId);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            return nbtBase != null;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static boolean hasDefaultAttribute(EntityType<?> type, String attrId) {
        Attribute attr = resolveAttribute(attrId);
        if (attr == null) return false;
        try {
            if (DefaultAttributes.hasSupplier((EntityType<? extends LivingEntity>) type)) {
                var supplier = DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type);
                return supplier.hasAttribute(attr);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static double readRawBase(@Nullable LivingEntity live, @Nullable CompoundTag snapshot, String attrId) {
        if (live != null) {
            Attribute attr = resolveAttribute(attrId);
            if (attr != null) {
                AttributeInstance inst = live.getAttribute(attr);
                if (inst != null) return inst.getBaseValue();
            }
        }
        if (snapshot != null) {
            Double nbtBase = readRawBaseFromNbt(snapshot, attrId);
            if (nbtBase != null) return nbtBase;
            String typeStr = snapshot.getString("EntityType");
            if (typeStr.isEmpty()) typeStr = snapshot.getString("id");
            ResourceLocation typeId = ResourceLocation.tryParse(typeStr);
            if (typeId != null) {
                EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(typeId);
                if (type != null) {
                    return readDefaultAttributeBase(type, attrId);
                }
            }
        }
        return 0.0;
    }

    @Nullable
    public static Double readRawBaseFromNbt(CompoundTag nbt, String attrId) {
        if (nbt == null) return null;
        String shortName = attrId.startsWith("minecraft:") ? attrId.substring(10) : attrId;
        if (nbt.contains("Attributes", Tag.TAG_LIST)) {
            ListTag list = nbt.getList("Attributes", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                String name = entry.getString("Name");
                if (attrId.equals(name) || shortName.equals(name)) {
                    return entry.getDouble("Base");
                }
            }
        }
        if (nbt.contains("attributes", Tag.TAG_LIST)) {
            ListTag list = nbt.getList("attributes", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                String id = entry.getString("id");
                if (attrId.equals(id) || shortName.equals(id)) {
                    return entry.getDouble("base");
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static double readDefaultAttributeBase(EntityType<?> type, String attrId) {
        Attribute attr = resolveAttribute(attrId);
        if (attr == null) return 0.0;
        try {
            if (DefaultAttributes.hasSupplier((EntityType<? extends LivingEntity>) type)) {
                var supplier = DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type);
                if (supplier.hasAttribute(attr)) {
                    return supplier.getBaseValue(attr);
                }
            }
        } catch (Throwable ignored) {
        }
        return 0.0;
    }

    public static boolean recordPetBaseStats(MinecraftServer server, UUID ownerUuid,
                                             @Nullable LivingEntity live, @Nullable CompoundTag snapshot) {
        if (server == null || ownerUuid == null) return false;
        if (isEntityBlacklisted(live, snapshot)) return false;
        PlayerStatCapSavedData saved = PlayerStatCapSavedData.get(server);
        TraitConfig config = TraitConfigManager.get();
        boolean changed = false;
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            if (!"player_highest_base".equalsIgnoreCase(attr.cap_source)) continue;
            if (!hasAttribute(live, snapshot, attr.attribute)) continue;
            double rawBase = readRawBase(live, snapshot, attr.attribute);
            if (saved.recordBaseStat(ownerUuid, attr.attribute, rawBase)) {
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Samples total attribute values (including all equipment/potion/mod modifiers) from the player itself
     * for attributes configured with {@code cap_source = "player_highest_total"}.
     */
    public static boolean recordPlayerTotalStats(MinecraftServer server, @Nullable ServerPlayer player) {
        if (server == null || player == null) return false;
        PlayerStatCapSavedData saved = PlayerStatCapSavedData.get(server);
        TraitConfig config = TraitConfigManager.get();
        boolean changed = false;
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            if (!"player_highest_total".equalsIgnoreCase(attr.cap_source)) continue;
            Attribute resolved = resolveAttribute(attr.attribute);
            if (resolved == null) continue;
            AttributeInstance inst = player.getAttribute(resolved);
            if (inst == null) continue;
            double totalVal = inst.getValue();
            if (saved.recordBaseStat(player.getUUID(), attr.attribute, totalVal)) {
                changed = true;
            }
        }
        return changed;
    }

    public static boolean seedOwnerHighWaterMarks(MinecraftServer server, UUID ownerUuid) {
        boolean changed = false;
        ServerPlayer player = server != null ? server.getPlayerList().getPlayer(ownerUuid) : null;
        if (player != null && recordPlayerTotalStats(server, player)) {
            changed = true;
        }
        for (PetRecord record : TrulyBestFriendsApi.listOwnerPets(server, ownerUuid)) {
            LivingEntity live = TrulyBestFriendsApi.findLoadedPet(server, record.petUuid());
            if (recordPetBaseStats(server, ownerUuid, live, record.snapshot())) {
                changed = true;
            }
        }
        return changed;
    }

    public static double getRuntimeAttributeMaxValue(String attrId) {
        if (attrId == null || attrId.isEmpty()) return Double.POSITIVE_INFINITY;
        Attribute attr = resolveAttribute(attrId);
        if (attr instanceof RangedAttribute ranged) {
            double max = ranged.getMaxValue();
            if (Double.isFinite(max) && max > 0.0) {
                return max;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    public static double sanitizeAttributeValue(String attrId, double value) {
        if (attrId == null || attrId.isEmpty() || !Double.isFinite(value)) return value;
        try {
            Attribute attr = resolveAttribute(attrId);
            if (attr != null) {
                return attr.sanitizeValue(value);
            }
        } catch (Throwable ignored) {
        }
        return value;
    }

    @Nullable
    public static String toTbfAttributeKey(String attrId) {
        if (attrId == null || attrId.isEmpty()) return null;
        return switch (attrId) {
            case "minecraft:generic.max_health" -> "max_health";
            case "minecraft:generic.armor" -> "armor";
            case "minecraft:generic.armor_toughness" -> "armor_toughness";
            case "minecraft:generic.movement_speed" -> "movement_speed";
            case "minecraft:generic.flying_speed" -> "flying_speed";
            case "minecraft:generic.attack_damage" -> "attack_damage";
            case "minecraft:generic.jump_strength", "minecraft:horse.jump_strength" -> "jump_strength";
            default -> null;
        };
    }

    public static double getEffectiveCap(MinecraftServer server, UUID ownerUuid, TraitConfig.TrainableAttributeConfig attr) {
        TraitConfig config = TraitConfigManager.get();
        double highWater = PlayerStatCapSavedData.get(server).getHighWater(ownerUuid, attr.attribute);
        return TraitMath.clampCapToRuntimeMax(
                TraitMath.effectiveCap(config, attr, highWater),
                getRuntimeAttributeMaxValue(attr.attribute));
    }

    public static Map<String, Double> getEffectiveCapsForPlayer(MinecraftServer server, UUID ownerUuid) {
        TraitConfig config = TraitConfigManager.get();
        Map<String, Double> map = new LinkedHashMap<>();
        for (TraitConfig.TrainableAttributeConfig attr : config.attribute_training.trainable_attributes) {
            map.put(attr.attribute, getEffectiveCap(server, ownerUuid, attr));
        }
        return map;
    }
}
