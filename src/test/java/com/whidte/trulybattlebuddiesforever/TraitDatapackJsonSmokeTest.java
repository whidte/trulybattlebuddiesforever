package com.whidte.trulybattlebuddiesforever;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.registry.BuiltinTraitDatapackGenerator;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

public final class TraitDatapackJsonSmokeTest {
    public static void main(String[] args) throws Exception {
        // 1. Built-in 9 traits must NOT be bundled directly in JAR data/
        Path oldDir = Path.of("src/main/resources/data/trulybattlebuddiesforever/pet_traits");
        require(!Files.exists(oldDir), "Built-in pet_traits must not remain in data/: " + oldDir.toAbsolutePath());

        Path tempRoot = Files.createTempDirectory("tbbf_datapack_smoke");
        try {
            Path datapacksDir = tempRoot.resolve("datapacks");
            boolean created = BuiltinTraitDatapackGenerator.ensureGenerated(datapacksDir, 15);
            require(created, "First ensureGenerated must create datapack");

            Path packDir = datapacksDir.resolve(BuiltinTraitDatapackGenerator.PACK_NAME);
            Path mcmeta = packDir.resolve("pack.mcmeta");
            require(Files.isRegularFile(mcmeta), "Missing generated pack.mcmeta");
            JsonObject mcmetaObj = TraitConfigManager.GSON.fromJson(Files.readString(mcmeta, StandardCharsets.UTF_8), JsonObject.class);
            require(mcmetaObj.getAsJsonObject("pack").get("pack_format").getAsInt() == 15, "pack_format mismatch");

            Path traitsDir = packDir.resolve("data/trulybattlebuddiesforever/pet_traits");
            require(Files.isDirectory(traitsDir), "Missing generated pet_traits directory");

            Map<String, PetTraitDefinition> loaded = new LinkedHashMap<>();
            try (var stream = Files.list(traitsDir)) {
                for (Path p : stream.toList()) {
                    if (!p.toString().endsWith(".json")) continue;
                    String raw = Files.readString(p, StandardCharsets.UTF_8);
                    JsonObject obj = TraitConfigManager.GSON.fromJson(raw, JsonObject.class);
                    PetTraitDefinition def = PetTraitDefinition.fromJson(p.getFileName().toString(), obj);
                    if (def.id().endsWith(":follow_range_bonus")) {
                        require(!def.enabled(), "follow_range_bonus must default to enabled=false");
                    } else {
                        require(def.enabled(), "Generated built-in trait must be enabled by default: " + def.id());
                    }
                    require(def.params() != null && def.params().size() > 0,
                            "Built-in trait JSON must contain non-empty params: " + def.id());
                    PetTraitDefinition roundTripped = PetTraitDefinition.fromJson(def.id(), def.toJson());
                    require(roundTripped.params() != null && roundTripped.params().equals(def.params()),
                            "params must survive toJson/fromJson round-trip: " + def.id());
                    loaded.put(def.id(), def);
                }
            }
            require(loaded.size() == 10, "Expected 10 generated built-in traits, got " + loaded.size());

            // 2. Deleting a generated JSON must NOT be overwritten/restored on subsequent calls
            Path deletedFile = traitsDir.resolve("follow_range_bonus.json");
            Files.delete(deletedFile);
            boolean recreated = BuiltinTraitDatapackGenerator.ensureGenerated(datapacksDir, 15);
            require(!recreated, "ensureGenerated must skip when pack directory already exists");
            require(!Files.exists(deletedFile), "Deleted trait JSON must not be restored");

            // 3. Datapack params override TraitConfig, and removing params restores baseConfig defaults
            TraitConfigManager.setForTest(new TraitConfig());
            PetTraitDefinition armorDef = loaded.get("trulybattlebuddiesforever:armor_to_toughness");
            JsonObject customArmorJson = armorDef.toJson();
            JsonArray newRatios = new JsonArray();
            newRatios.add(0.6);
            newRatios.add(1.0);
            newRatios.add(1.5);
            customArmorJson.getAsJsonObject("params").add("ratios", newRatios);
            PetTraitDefinition overriddenArmor = PetTraitDefinition.fromJson(armorDef.id(), customArmorJson);
            Map<String, PetTraitDefinition> overrideMap = new LinkedHashMap<>(loaded);
            overrideMap.put(overriddenArmor.id(), overriddenArmor);
            TraitConfig overriddenCfg = TraitConfigManager.applyDatapackOverrides(overrideMap.values());
            require(Math.abs(overriddenCfg.armor_to_toughness.ratios[0] - 0.6) < 1e-6
                    && Math.abs(overriddenCfg.armor_to_toughness.ratios[1] - 1.0) < 1e-6
                    && Math.abs(overriddenCfg.armor_to_toughness.ratios[2] - 1.5) < 1e-6,
                    "Datapack params must override armor_to_toughness ratios");

            JsonObject noParamsArmorJson = armorDef.toJson();
            noParamsArmorJson.remove("params");
            Map<String, PetTraitDefinition> fallbackMap = new LinkedHashMap<>(loaded);
            fallbackMap.put(armorDef.id(), PetTraitDefinition.fromJson(armorDef.id(), noParamsArmorJson));
            TraitConfig fallbackCfg = TraitConfigManager.applyDatapackOverrides(fallbackMap.values());
            require(Math.abs(fallbackCfg.armor_to_toughness.ratios[0] - 0.5) < 1e-6,
                    "Removing params must fall back to baseConfig default");

            // 4. Synthetic 4th attack trait with item + #tag dual cost & disabled trait check
            String customJson = """
                    {
                      "id": "custompack:thunder_claw",
                      "category": "attack",
                      "icon": "item:minecraft:lightning_rod",
                      "maxTier": 3,
                      "effectType": "trulybattlebuddiesforever:overflow_armor_penetration",
                      "sortOrder": 99,
                      "upgradeCosts": {
                        "1": [
                          {"item": "minecraft:copper_ingot", "count": 4},
                          {"tag": "#minecraft:planks", "count": 8}
                        ]
                      }
                    }
                    """;
            PetTraitDefinition custom = PetTraitDefinition.fromJson("custompack:thunder_claw",
                    TraitConfigManager.GSON.fromJson(customJson, JsonObject.class));
            require(custom.enabled(), "Custom trait omitting enabled must default to true");
            loaded.put(custom.id(), custom);
            loaded.remove("trulybattlebuddiesforever:follow_range_bonus");

            JsonObject disabledLifestealJson = loaded.get("trulybattlebuddiesforever:lifesteal").toJson();
            disabledLifestealJson.addProperty("enabled", false);
            PetTraitDefinition disabledLifesteal = PetTraitDefinition.fromJson("trulybattlebuddiesforever:lifesteal", disabledLifestealJson);
            require(!disabledLifesteal.enabled(), "enabled=false must parse as false");
            require(!PetTraitDefinition.fromJson(disabledLifesteal.id(), disabledLifesteal.toJson()).enabled(),
                    "enabled=false must survive toJson/fromJson round-trip");
            loaded.put(disabledLifesteal.id(), disabledLifesteal);

            PetTraitManager.setDefinitions(loaded);

            require(PetTraitManager.forCategory("defense").size() == 3, "3 defense traits");
            require(PetTraitManager.forCategory("attack").size() == 4, "4 attack traits incl. custom");
            require(PetTraitManager.forCategory("special").size() == 2, "2 special traits (stride + thou_shalt_not_die)");
            require(custom.costsForTier(1).size() == 2 && custom.costsForTier(1).get(1).isTag(),
                    "Custom trait dual cost with tag must parse cleanly");

            PetTraitData petData = new PetTraitData();
            petData.unlockedTiers.put("trulybattlebuddiesforever:follow_range_bonus", 3);
            petData.equippedTraits.put("special", "trulybattlebuddiesforever:follow_range_bonus");
            require(petData.getEquippedTier("trulybattlebuddiesforever:follow_range_bonus") == 0,
                    "Removed trait must return equipped tier 0");

            petData.unlockedTiers.put("trulybattlebuddiesforever:lifesteal", 2);
            petData.equippedTraits.put("special", "trulybattlebuddiesforever:lifesteal");
            require(petData.getEquippedTier("trulybattlebuddiesforever:lifesteal") == 0,
                    "Disabled trait (enabled=false) must return equipped tier 0");

            petData.unlockedTiers.put("trulybattlebuddiesforever:movement_speed_percent", 2);
            petData.equippedTraits.put("special", "trulybattlebuddiesforever:movement_speed_percent");
            require(petData.getEquippedTier("trulybattlebuddiesforever:movement_speed_percent") == 2,
                    "Active trait must return its equipped tier");

            PetTraitManager.clear();
            System.out.println("TraitDatapackJsonSmokeTest: passed");
        } finally {
            try (var walk = Files.walk(tempRoot)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
