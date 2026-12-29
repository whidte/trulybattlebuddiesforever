package com.whidte.trulybattlebuddiesforever.registry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads all trait definitions from data/&lt;namespace&gt;/pet_traits/*.json.
 */
public final class PetTraitManager extends SimpleJsonResourceReloadListener {
    public static final String DIRECTORY = "pet_traits";
    private static final Logger LOGGER = LoggerFactory.getLogger(PetTraitManager.class);
    private static volatile Map<String, PetTraitDefinition> definitions = Map.of();
    private static volatile List<PetTraitDefinition> sortedAll = List.of();
    private static volatile Map<String, List<PetTraitDefinition>> byCategory = Map.of();
    private static volatile boolean registryInitialized = false;

    public PetTraitManager() {
        super(TraitConfigManager.GSON, DIRECTORY);
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> resources, ResourceManager resourceManager,
                         ProfilerFiller profiler) {
        loadAndApply(resources);
    }

    public static void reloadFromResourceManager(ResourceManager resourceManager) {
        Map<ResourceLocation, JsonElement> resources = new LinkedHashMap<>();
        SimpleJsonResourceReloadListener.scanDirectory(resourceManager, DIRECTORY, TraitConfigManager.GSON, resources);
        loadAndApply(resources);
    }

    private static void loadAndApply(Map<ResourceLocation, JsonElement> resources) {
        TraitConfigManager.reload();
        Map<String, PetTraitDefinition> parsed = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, JsonElement> entry : resources.entrySet()) {
            try {
                JsonElement el = entry.getValue();
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                PetTraitDefinition def = PetTraitDefinition.fromJson(entry.getKey().toString(), obj);
                if (!def.enabled()) {
                    LOGGER.info("Skipping disabled pet trait {}", def.id());
                    continue;
                }
                parsed.put(def.id(), def);
            } catch (Exception e) {
                LOGGER.error("Failed to parse pet trait {}: {}", entry.getKey(), e.getMessage());
            }
        }
        TraitConfigManager.applyDatapackOverrides(parsed.values());
        setDefinitions(parsed);
        LOGGER.info("Loaded {} pet trait definitions.", parsed.size());
    }

    public static void setDefinitions(Map<String, PetTraitDefinition> map) {
        Map<String, PetTraitDefinition> copy = new LinkedHashMap<>();
        for (Map.Entry<String, PetTraitDefinition> entry : map.entrySet()) {
            PetTraitDefinition def = entry.getValue();
            if (def != null && def.enabled()) {
                copy.put(entry.getKey(), def);
            }
        }
        List<PetTraitDefinition> all = new ArrayList<>(copy.values());
        all.sort(Comparator.comparingInt(PetTraitDefinition::sortOrder).thenComparing(PetTraitDefinition::id));

        Map<String, List<PetTraitDefinition>> grouped = new LinkedHashMap<>();
        for (PetTraitDefinition def : all) {
            grouped.computeIfAbsent(def.category(), k -> new ArrayList<>()).add(def);
        }
        Map<String, List<PetTraitDefinition>> immutableGrouped = new LinkedHashMap<>();
        for (Map.Entry<String, List<PetTraitDefinition>> entry : grouped.entrySet()) {
            immutableGrouped.put(entry.getKey(), Collections.unmodifiableList(entry.getValue()));
        }

        definitions = Collections.unmodifiableMap(copy);
        sortedAll = Collections.unmodifiableList(all);
        byCategory = Collections.unmodifiableMap(immutableGrouped);
        registryInitialized = true;
    }

    public static boolean isTraitActive(String traitId) {
        if (traitId == null || traitId.isEmpty()) return false;
        if (!registryInitialized) return true;
        return definitions.containsKey(traitId);
    }

    public static void clear() {
        definitions = Map.of();
        sortedAll = List.of();
        byCategory = Map.of();
        registryInitialized = false;
    }

    @Nullable
    public static PetTraitDefinition get(String id) {
        return id == null ? null : definitions.get(id);
    }

    @Nullable
    public static PetTraitDefinition get(ResourceLocation id) {
        return id == null ? null : definitions.get(id.toString());
    }

    public static List<PetTraitDefinition> all() {
        return sortedAll;
    }

    public static List<PetTraitDefinition> forCategory(String category) {
        return byCategory.getOrDefault(category, List.of());
    }
}
