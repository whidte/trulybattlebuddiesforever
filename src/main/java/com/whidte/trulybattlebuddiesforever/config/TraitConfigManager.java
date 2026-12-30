package com.whidte.trulybattlebuddiesforever.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;

public final class TraitConfigManager {
    public static final String FILE_NAME = "trulybattlebuddiesforever_traits.json";
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Logger LOGGER = LoggerFactory.getLogger(TraitConfigManager.class);

    private static volatile TraitConfig baseConfig = new TraitConfig();
    private static volatile TraitConfig current = new TraitConfig();
    private static volatile Path configPath;

    private TraitConfigManager() {}

    public static TraitConfig get() {
        return current;
    }

    public static void setForTest(TraitConfig config) {
        TraitConfig resolved = config != null ? config : new TraitConfig();
        baseConfig = resolved;
        current = resolved;
    }

    public static void applySynced(TraitConfig synced) {
        current = sanitize(synced);
    }

    public static void init(Path configDir) {
        configPath = configDir.resolve(FILE_NAME);
        reload();
    }

    public static synchronized TraitConfig reload() {
        if (configPath == null) return current;
        try {
            Files.createDirectories(configPath.getParent());
            if (!Files.isRegularFile(configPath)) {
                TraitConfig defaults = new TraitConfig();
                writeFile(configPath, defaults);
                baseConfig = defaults;
                current = defaults;
                return current;
            }
            try (Reader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
                JsonObject rawObj = GSON.fromJson(reader, JsonObject.class);
                TraitConfig loaded = sanitize(GSON.fromJson(rawObj, TraitConfig.class));
                if (migrateIfNeeded(rawObj, loaded)) {
                    writeFile(configPath, loaded);
                }
                baseConfig = loaded;
                current = loaded;
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load {}: {}", configPath, e.getMessage());
        }
        return current;
    }

    public static boolean migrateIfNeeded(@Nullable JsonObject rawObj, TraitConfig loaded) {
        if (loaded == null) return false;
        int version = (rawObj != null && rawObj.has("config_version") && rawObj.get("config_version").isJsonPrimitive())
                ? rawObj.get("config_version").getAsInt()
                : 1;
        if (version >= TraitConfig.CURRENT_CONFIG_VERSION) {
            return false;
        }
        boolean hasFlying = false;
        for (TraitConfig.TrainableAttributeConfig a : loaded.attribute_training.trainable_attributes) {
            if (a != null && "minecraft:generic.flying_speed".equals(a.attribute)) {
                hasFlying = true;
                break;
            }
        }
        if (!hasFlying) {
            TraitConfig defaults = new TraitConfig();
            for (TraitConfig.TrainableAttributeConfig defAttr : defaults.attribute_training.trainable_attributes) {
                if ("minecraft:generic.flying_speed".equals(defAttr.attribute)) {
                    loaded.attribute_training.trainable_attributes.add(defAttr);
                    break;
                }
            }
        }
        loaded.config_version = TraitConfig.CURRENT_CONFIG_VERSION;
        return true;
    }

    public static synchronized TraitConfig applyDatapackOverrides(Collection<PetTraitDefinition> defs) {
        JsonObject root = GSON.toJsonTree(baseConfig).getAsJsonObject();
        if (defs != null) {
            for (PetTraitDefinition def : defs) {
                if (def == null || def.params() == null || def.params().size() == 0) continue;
                String sectionKey = resolveBuiltinConfigKey(def.effectType(), def.id());
                if (sectionKey == null) continue;
                JsonObject sub = (root.has(sectionKey) && root.get(sectionKey).isJsonObject())
                        ? root.getAsJsonObject(sectionKey)
                        : new JsonObject();
                for (Map.Entry<String, JsonElement> entry : def.params().entrySet()) {
                    sub.add(entry.getKey(), entry.getValue().deepCopy());
                }
                root.add(sectionKey, sub);
            }
        }
        current = sanitize(GSON.fromJson(root, TraitConfig.class));
        return current;
    }

    @Nullable
    private static String resolveBuiltinConfigKey(@Nullable String effectType, @Nullable String id) {
        String key = (effectType != null && !effectType.isEmpty()) ? effectType : id;
        if (key == null) return null;
        if (key.endsWith(":absorption_shield")) return "absorption_shield";
        if (key.endsWith(":armor_to_toughness")) return "armor_to_toughness";
        if (key.endsWith(":nine_linked_rings")) return "nine_linked_rings";
        if (key.endsWith(":auto_defensive_counter")) return "auto_defensive_counter";
        if (key.endsWith(":short_burst_detonation")) return "short_burst_detonation";
        if (key.endsWith(":overflow_armor_penetration")) return "overflow_armor_penetration";
        if (key.endsWith(":lifesteal")) return "lifesteal";
        if (key.endsWith(":movement_speed_percent")) return "movement_speed_percent";
        if (key.endsWith(":follow_range_bonus")) return "follow_range_bonus";
        if (key.endsWith(":thou_shalt_not_die")) return "thou_shalt_not_die";
        return null;
    }

    private static void writeFile(Path path, TraitConfig config) throws IOException {
        try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(config, writer);
        }
    }

    private static TraitConfig sanitize(TraitConfig loaded) {
        TraitConfig defaults = new TraitConfig();
        if (loaded == null) return defaults;
        if (loaded.system == null) loaded.system = defaults.system;
        if (loaded.system.entity_blacklist == null) {
            loaded.system.entity_blacklist = defaults.system.entity_blacklist;
        }
        if (loaded.system.hp_soft_cap == null) loaded.system.hp_soft_cap = defaults.system.hp_soft_cap;
        if (loaded.attribute_training == null) loaded.attribute_training = defaults.attribute_training;
        if (loaded.attribute_training.category_unlock_nodes == null) {
            loaded.attribute_training.category_unlock_nodes = defaults.attribute_training.category_unlock_nodes;
        }
        if (loaded.attribute_training.trainable_attributes == null) {
            loaded.attribute_training.trainable_attributes = defaults.attribute_training.trainable_attributes;
        } else {
            for (TraitConfig.TrainableAttributeConfig a : loaded.attribute_training.trainable_attributes) {
                if (a != null && "minecraft:generic.flying_speed".equals(a.attribute)) {
                    a.require_existing_attribute = true;
                }
            }
        }
        if (loaded.absorption_shield == null) {
            loaded.absorption_shield = defaults.absorption_shield;
        } else {
            if (loaded.absorption_shield.flat_amount < 0.0 || !Double.isFinite(loaded.absorption_shield.flat_amount)) {
                loaded.absorption_shield.flat_amount = defaults.absorption_shield.flat_amount;
            }
            if (loaded.absorption_shield.max_health_fraction < 0.0 || !Double.isFinite(loaded.absorption_shield.max_health_fraction)) {
                loaded.absorption_shield.max_health_fraction = defaults.absorption_shield.max_health_fraction;
            }
            if (loaded.absorption_shield.pulse_interval_ticks == null
                    || loaded.absorption_shield.pulse_interval_ticks.length == 0) {
                loaded.absorption_shield.pulse_interval_ticks = defaults.absorption_shield.pulse_interval_ticks;
            }
        }
        if (loaded.armor_to_toughness == null) {
            loaded.armor_to_toughness = defaults.armor_to_toughness;
        } else {
            if (loaded.armor_to_toughness.ratios == null || loaded.armor_to_toughness.ratios.length == 0) {
                loaded.armor_to_toughness.ratios = defaults.armor_to_toughness.ratios;
            }
            if (loaded.armor_to_toughness.break_cooldown_seconds == null
                    || loaded.armor_to_toughness.break_cooldown_seconds.length == 0) {
                loaded.armor_to_toughness.break_cooldown_seconds = defaults.armor_to_toughness.break_cooldown_seconds;
            }
            if (loaded.armor_to_toughness.out_of_combat_refill_seconds <= 0.0) {
                loaded.armor_to_toughness.out_of_combat_refill_seconds = defaults.armor_to_toughness.out_of_combat_refill_seconds;
            }
            if (loaded.armor_to_toughness.regen_interval_ticks <= 0) {
                loaded.armor_to_toughness.regen_interval_ticks = defaults.armor_to_toughness.regen_interval_ticks;
            }
            if (loaded.armor_to_toughness.regen_amount < 0.0
                    || !Double.isFinite(loaded.armor_to_toughness.regen_amount)) {
                loaded.armor_to_toughness.regen_amount = defaults.armor_to_toughness.regen_amount;
            }
        }
        if (loaded.nine_linked_rings == null) loaded.nine_linked_rings = defaults.nine_linked_rings;
        if (loaded.auto_defensive_counter == null) loaded.auto_defensive_counter = defaults.auto_defensive_counter;
        if (loaded.short_burst_detonation == null) loaded.short_burst_detonation = defaults.short_burst_detonation;
        if (loaded.overflow_armor_penetration == null) loaded.overflow_armor_penetration = defaults.overflow_armor_penetration;
        if (loaded.lifesteal == null) loaded.lifesteal = defaults.lifesteal;
        if (loaded.movement_speed_percent == null) {
            loaded.movement_speed_percent = defaults.movement_speed_percent;
        } else {
            if (loaded.movement_speed_percent.tiers == null || loaded.movement_speed_percent.tiers.length == 0) {
                loaded.movement_speed_percent.tiers = defaults.movement_speed_percent.tiers;
            }
            if (loaded.movement_speed_percent.step_height_bonus == null
                    || loaded.movement_speed_percent.step_height_bonus.length == 0) {
                loaded.movement_speed_percent.step_height_bonus = defaults.movement_speed_percent.step_height_bonus;
            }
        }
        if (loaded.follow_range_bonus == null) loaded.follow_range_bonus = defaults.follow_range_bonus;
        if (loaded.thou_shalt_not_die == null) {
            loaded.thou_shalt_not_die = defaults.thou_shalt_not_die;
        } else {
            if (loaded.thou_shalt_not_die.max_charges == null || loaded.thou_shalt_not_die.max_charges.length == 0) {
                loaded.thou_shalt_not_die.max_charges = defaults.thou_shalt_not_die.max_charges;
            }
            if (loaded.thou_shalt_not_die.charge_cooldown_ticks < 1L) {
                loaded.thou_shalt_not_die.charge_cooldown_ticks = defaults.thou_shalt_not_die.charge_cooldown_ticks;
            }
            if (loaded.thou_shalt_not_die.survive_health <= 0.0 || !Double.isFinite(loaded.thou_shalt_not_die.survive_health)) {
                loaded.thou_shalt_not_die.survive_health = defaults.thou_shalt_not_die.survive_health;
            }
        }
        return loaded;
    }

    public static String toJson(TraitConfig config) {
        return GSON.toJson(config);
    }

    public static TraitConfig fromJson(String json) {
        return sanitize(GSON.fromJson(json, TraitConfig.class));
    }
}
