package com.whidte.trulybattlebuddiesforever.registry;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure data model for a datapack-driven pet trait definition (data/&lt;ns&gt;/pet_traits/*.json).
 */
public record PetTraitDefinition(
        String id,
        boolean enabled,
        String category,
        String icon,
        int maxTier,
        String effectType,
        int sortOrder,
        Map<Integer, List<CostEntry>> upgradeCosts,
        String displayName,
        String description,
        List<String> metricLabels,
        List<TraitEffect> effects,
        @Nullable JsonObject params
) {
    public record CostEntry(boolean isTag, String targetId, int count) {
        public static CostEntry parse(JsonObject obj) {
            int count = obj.has("count") ? Math.max(1, obj.get("count").getAsInt()) : 1;
            if (obj.has("tag")) {
                String raw = obj.get("tag").getAsString().trim();
                if (raw.startsWith("#")) raw = raw.substring(1);
                return new CostEntry(true, raw, count);
            }
            if (obj.has("item")) {
                return new CostEntry(false, obj.get("item").getAsString().trim(), count);
            }
            throw new IllegalArgumentException("CostEntry requires 'item' or 'tag': " + obj);
        }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            if (isTag) obj.addProperty("tag", targetId);
            else obj.addProperty("item", targetId);
            obj.addProperty("count", count);
            return obj;
        }
    }

    /**
     * Declarative data-driven effect entry inside a trait JSON's {@code "effects"} array.
     */
    public record TraitEffect(
            String type,
            String attribute,
            String operation,
            String effect,
            String target,
            double[] amounts,
            double[] attackRatios,
            double[] targetMaxHpRatios,
            double[] maxHpRatios,
            double[] reflectRatios,
            double[] chances,
            double[] cooldowns,
            int[] amplifiers,
            int[] durations,
            int intervalTicks,
            double armorIgnoreRatio,
            int setFireSeconds,
            double targetHpBelowRatio,
            double targetHpAboveRatio,
            double selfHpBelowRatio,
            boolean onlyInCombat,
            boolean onlyOutOfCombat,
            boolean ambient,
            boolean showParticles
    ) {
        public double pickAmount(int tier, double fallback) {
            return pickDouble(amounts, tier, fallback);
        }

        public double pickAttackRatio(int tier) {
            return pickDouble(attackRatios, tier, 0.0);
        }

        public double pickTargetMaxHpRatio(int tier) {
            return pickDouble(targetMaxHpRatios, tier, 0.0);
        }

        public double pickMaxHpRatio(int tier) {
            return pickDouble(maxHpRatios, tier, 0.0);
        }

        public double pickReflectRatio(int tier) {
            return pickDouble(reflectRatios, tier, 0.0);
        }

        public double pickChance(int tier) {
            return pickDouble(chances, tier, 1.0);
        }

        public double pickCooldownSeconds(int tier) {
            return pickDouble(cooldowns, tier, 0.0);
        }

        public int pickAmplifier(int tier) {
            return pickInt(amplifiers, tier, 0);
        }

        public int pickDurationTicks(int tier) {
            return Math.max(1, pickInt(durations, tier, 60));
        }

        public static double pickDouble(double[] arr, int tier, double fallback) {
            if (arr == null || arr.length == 0) return fallback;
            int idx = Math.max(0, Math.min(arr.length - 1, tier - 1));
            return arr[idx];
        }

        public static int pickInt(int[] arr, int tier, int fallback) {
            if (arr == null || arr.length == 0) return fallback;
            int idx = Math.max(0, Math.min(arr.length - 1, tier - 1));
            return arr[idx];
        }

        public static TraitEffect fromJson(JsonObject obj) {
            String type = getStr(obj, "type", "").toLowerCase(java.util.Locale.ROOT);
            String attribute = getStr(obj, "attribute", "");
            String operation = getStr(obj, "operation", "add").toLowerCase(java.util.Locale.ROOT);
            String effect = getStr(obj, "effect", "");
            String target = getStr(obj, "target", "").toLowerCase(java.util.Locale.ROOT);

            double[] amounts = readDoubleArray(obj, "amounts", "amount");
            if (amounts.length == 0) amounts = readDoubleArray(obj, "multipliers", "multiplier");
            if (amounts.length == 0) amounts = readDoubleArray(obj, "reductions", "reduction");

            double[] attackRatios = readDoubleArray(obj, "attackRatios", "attackRatio");
            double[] targetMaxHpRatios = readDoubleArray(obj, "targetMaxHpRatios", "targetMaxHpRatio");
            double[] maxHpRatios = readDoubleArray(obj, "maxHpRatios", "maxHpRatio");
            double[] reflectRatios = readDoubleArray(obj, "reflectRatios", "reflectRatio");
            double[] chances = readDoubleArray(obj, "chances", "chance");
            double[] cooldowns = readDoubleArray(obj, "cooldowns", "cooldownSeconds");
            int[] amplifiers = readIntArray(obj, "amplifiers", "amplifier");
            int[] durations = readIntArray(obj, "durations", "durationTicks");

            int intervalTicks = obj.has("intervalTicks") ? Math.max(1, obj.get("intervalTicks").getAsInt()) : 20;
            double armorIgnoreRatio = obj.has("armorIgnoreRatio") ? obj.get("armorIgnoreRatio").getAsDouble() : 0.0;
            int setFireSeconds = obj.has("setFireSeconds") ? Math.max(0, obj.get("setFireSeconds").getAsInt()) : 0;
            double targetHpBelowRatio = obj.has("targetHpBelowRatio") ? obj.get("targetHpBelowRatio").getAsDouble() : 0.0;
            double targetHpAboveRatio = obj.has("targetHpAboveRatio") ? obj.get("targetHpAboveRatio").getAsDouble() : 0.0;
            double selfHpBelowRatio = obj.has("selfHpBelowRatio") ? obj.get("selfHpBelowRatio").getAsDouble() : 0.0;
            boolean onlyInCombat = obj.has("onlyInCombat") && obj.get("onlyInCombat").getAsBoolean();
            boolean onlyOutOfCombat = obj.has("onlyOutOfCombat") && obj.get("onlyOutOfCombat").getAsBoolean();
            boolean ambient = !obj.has("ambient") || obj.get("ambient").getAsBoolean();
            boolean showParticles = obj.has("showParticles") && obj.get("showParticles").getAsBoolean();

            return new TraitEffect(
                    type, attribute, operation, effect, target,
                    amounts, attackRatios, targetMaxHpRatios, maxHpRatios, reflectRatios,
                    chances, cooldowns, amplifiers, durations,
                    intervalTicks, armorIgnoreRatio, setFireSeconds,
                    targetHpBelowRatio, targetHpAboveRatio, selfHpBelowRatio,
                    onlyInCombat, onlyOutOfCombat, ambient, showParticles
            );
        }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", type);
            if (!attribute.isEmpty()) obj.addProperty("attribute", attribute);
            if (!operation.isEmpty() && !"add".equals(operation)) obj.addProperty("operation", operation);
            if (!effect.isEmpty()) obj.addProperty("effect", effect);
            if (!target.isEmpty()) obj.addProperty("target", target);
            writeDoubleArray(obj, "amounts", amounts);
            writeDoubleArray(obj, "attackRatios", attackRatios);
            writeDoubleArray(obj, "targetMaxHpRatios", targetMaxHpRatios);
            writeDoubleArray(obj, "maxHpRatios", maxHpRatios);
            writeDoubleArray(obj, "reflectRatios", reflectRatios);
            writeDoubleArray(obj, "chances", chances);
            writeDoubleArray(obj, "cooldowns", cooldowns);
            writeIntArray(obj, "amplifiers", amplifiers);
            writeIntArray(obj, "durations", durations);
            if (intervalTicks != 20) obj.addProperty("intervalTicks", intervalTicks);
            if (armorIgnoreRatio > 0.0) obj.addProperty("armorIgnoreRatio", armorIgnoreRatio);
            if (setFireSeconds > 0) obj.addProperty("setFireSeconds", setFireSeconds);
            if (targetHpBelowRatio > 0.0) obj.addProperty("targetHpBelowRatio", targetHpBelowRatio);
            if (targetHpAboveRatio > 0.0) obj.addProperty("targetHpAboveRatio", targetHpAboveRatio);
            if (selfHpBelowRatio > 0.0) obj.addProperty("selfHpBelowRatio", selfHpBelowRatio);
            if (onlyInCombat) obj.addProperty("onlyInCombat", true);
            if (onlyOutOfCombat) obj.addProperty("onlyOutOfCombat", true);
            if (!ambient) obj.addProperty("ambient", false);
            if (showParticles) obj.addProperty("showParticles", true);
            return obj;
        }
    }

    public List<CostEntry> costsForTier(int tier) {
        return upgradeCosts.getOrDefault(tier, List.of());
    }

    public String metricLabelForTier(int tier) {
        if (metricLabels == null || metricLabels.isEmpty()) return "";
        int idx = Math.max(0, Math.min(metricLabels.size() - 1, tier - 1));
        return metricLabels.get(idx);
    }

    public static PetTraitDefinition fromJson(String fallbackId, JsonObject json) {
        String id = json.has("id") ? json.get("id").getAsString().trim() : fallbackId;
        boolean enabled = !json.has("enabled") || json.get("enabled").getAsBoolean();
        String category = json.has("category") ? json.get("category").getAsString().trim() : "defense";
        String icon = json.has("icon") ? json.get("icon").getAsString().trim() : "";
        int maxTier = json.has("maxTier") ? Math.max(1, json.get("maxTier").getAsInt()) : 3;
        String effectType = json.has("effectType") ? json.get("effectType").getAsString().trim() : id;
        int sortOrder = json.has("sortOrder") ? json.get("sortOrder").getAsInt() : 100;
        String displayName = getStr(json, "displayName", "");
        String description = getStr(json, "description", "");

        List<String> metricLabels = new ArrayList<>();
        if (json.has("metricLabels") && json.get("metricLabels").isJsonArray()) {
            for (JsonElement el : json.getAsJsonArray("metricLabels")) {
                if (el != null && el.isJsonPrimitive()) {
                    metricLabels.add(el.getAsString());
                }
            }
        }

        List<TraitEffect> effects = new ArrayList<>();
        if (json.has("effects") && json.get("effects").isJsonArray()) {
            for (JsonElement el : json.getAsJsonArray("effects")) {
                if (el != null && el.isJsonObject()) {
                    TraitEffect eff = TraitEffect.fromJson(el.getAsJsonObject());
                    if (!eff.type().isEmpty()) {
                        effects.add(eff);
                    }
                }
            }
        }

        Map<Integer, List<CostEntry>> costs = new LinkedHashMap<>();
        if (json.has("upgradeCosts") && json.get("upgradeCosts").isJsonObject()) {
            JsonObject costObj = json.getAsJsonObject("upgradeCosts");
            List<Integer> tiers = new ArrayList<>();
            for (String key : costObj.keySet()) {
                tiers.add(Integer.parseInt(key.trim()));
            }
            tiers.sort(Comparator.naturalOrder());
            for (int tier : tiers) {
                JsonElement el = costObj.get(String.valueOf(tier));
                List<CostEntry> list = new ArrayList<>();
                if (el != null && el.isJsonArray()) {
                    for (JsonElement entry : el.getAsJsonArray()) {
                        if (entry.isJsonObject()) {
                            list.add(CostEntry.parse(entry.getAsJsonObject()));
                        }
                    }
                }
                costs.put(tier, Collections.unmodifiableList(list));
            }
        }
        JsonObject params = (json.has("params") && json.get("params").isJsonObject())
                ? json.getAsJsonObject("params").deepCopy()
                : null;
        return new PetTraitDefinition(id, enabled, category, icon, maxTier, effectType, sortOrder,
                Collections.unmodifiableMap(costs),
                displayName, description,
                Collections.unmodifiableList(metricLabels),
                Collections.unmodifiableList(effects),
                params);
    }

    public JsonObject toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", id);
        obj.addProperty("enabled", enabled);
        obj.addProperty("category", category);
        obj.addProperty("icon", icon);
        obj.addProperty("maxTier", maxTier);
        obj.addProperty("effectType", effectType);
        obj.addProperty("sortOrder", sortOrder);
        if (!displayName.isEmpty()) obj.addProperty("displayName", displayName);
        if (!description.isEmpty()) obj.addProperty("description", description);
        if (!metricLabels.isEmpty()) {
            JsonArray labelsArr = new JsonArray();
            for (String s : metricLabels) labelsArr.add(s);
            obj.add("metricLabels", labelsArr);
        }
        if (!effects.isEmpty()) {
            JsonArray effArr = new JsonArray();
            for (TraitEffect e : effects) effArr.add(e.toJson());
            obj.add("effects", effArr);
        }
        if (params != null && params.size() > 0) {
            obj.add("params", params.deepCopy());
        }
        JsonObject costsObj = new JsonObject();
        for (Map.Entry<Integer, List<CostEntry>> entry : upgradeCosts.entrySet()) {
            JsonArray arr = new JsonArray();
            for (CostEntry c : entry.getValue()) {
                arr.add(c.toJson());
            }
            costsObj.add(String.valueOf(entry.getKey()), arr);
        }
        obj.add("upgradeCosts", costsObj);
        return obj;
    }

    private static String getStr(JsonObject obj, String key, String fallback) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return fallback;
        return obj.get(key).getAsString().trim();
    }

    private static double[] readDoubleArray(JsonObject obj, String arrayKey, String scalarKey) {
        if (obj.has(arrayKey) && obj.get(arrayKey).isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray(arrayKey);
            double[] out = new double[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                out[i] = arr.get(i).getAsDouble();
            }
            return out;
        }
        if (obj.has(scalarKey) && obj.get(scalarKey).isJsonPrimitive()) {
            return new double[]{obj.get(scalarKey).getAsDouble()};
        }
        return new double[0];
    }

    private static int[] readIntArray(JsonObject obj, String arrayKey, String scalarKey) {
        if (obj.has(arrayKey) && obj.get(arrayKey).isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray(arrayKey);
            int[] out = new int[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                out[i] = arr.get(i).getAsInt();
            }
            return out;
        }
        if (obj.has(scalarKey) && obj.get(scalarKey).isJsonPrimitive()) {
            return new int[]{obj.get(scalarKey).getAsInt()};
        }
        return new int[0];
    }

    private static void writeDoubleArray(JsonObject obj, String key, double[] arr) {
        if (arr == null || arr.length == 0) return;
        JsonArray ja = new JsonArray();
        for (double v : arr) ja.add(v);
        obj.add(key, ja);
    }

    private static void writeIntArray(JsonObject obj, String key, int[] arr) {
        if (arr == null || arr.length == 0) return;
        JsonArray ja = new JsonArray();
        for (int v : arr) ja.add(v);
        obj.add(key, ja);
    }
}
