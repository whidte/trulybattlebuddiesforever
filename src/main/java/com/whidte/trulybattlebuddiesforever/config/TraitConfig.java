package com.whidte.trulybattlebuddiesforever.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure RPG trait & training configuration (serialized to config/trulybattlebuddiesforever_traits.json).
 * No vanilla/rpg mode split; artificial caps removed while preserving core progression and physics safety bounds.
 */
public final class TraitConfig {
    public static final int CURRENT_CONFIG_VERSION = 2;
    public int config_version = CURRENT_CONFIG_VERSION;
    public SystemConfig system = new SystemConfig();
    public AttributeTrainingConfig attribute_training = new AttributeTrainingConfig();
    public AbsorptionShieldConfig absorption_shield = new AbsorptionShieldConfig();
    public ArmorToToughnessConfig armor_to_toughness = new ArmorToToughnessConfig();
    public NineLinkedRingsConfig nine_linked_rings = new NineLinkedRingsConfig();
    public AutoDefensiveCounterConfig auto_defensive_counter = new AutoDefensiveCounterConfig();
    public ShortBurstDetonationConfig short_burst_detonation = new ShortBurstDetonationConfig();
    public OverflowArmorPenetrationConfig overflow_armor_penetration = new OverflowArmorPenetrationConfig();
    public LifestealConfig lifesteal = new LifestealConfig();
    public MovementSpeedPercentConfig movement_speed_percent = new MovementSpeedPercentConfig();
    public FollowRangeBonusConfig follow_range_bonus = new FollowRangeBonusConfig();
    public ThouShaltNotDieConfig thou_shalt_not_die = new ThouShaltNotDieConfig();

    public static final class SystemConfig {
        public List<String> default_categories = new ArrayList<>(List.of("defense", "attack", "special"));
        public boolean disable_ally_pet_collision = true;
        public boolean allow_switch_in_combat = false;
        public double combat_lock_seconds = 5.0;
        public double switch_cooldown_seconds = 5.0;
        public List<String> entity_blacklist = new ArrayList<>(List.of(
                "modulargolems:*",
                "touhou_little_maid:maid"
        ));
        public HpSoftCapConfig hp_soft_cap = new HpSoftCapConfig();
    }

    public static final class HpSoftCapConfig {
        public boolean enabled = true;
        public double t1 = 60.0;
        public double t2 = 160.0;
        public double slope1 = 0.35;
        public double slope2 = 0.15;

        public double computeEffectiveHp(double maxHp) {
            if (!enabled || maxHp <= t1) return Math.max(0.0, maxHp);
            if (maxHp <= t2) return t1 + (maxHp - t1) * slope1;
            return t1 + (t2 - t1) * slope1 + (maxHp - t2) * slope2;
        }
    }

    public static final class AttributeTrainingConfig {
        public boolean enabled = true;
        public double cap_ratio = 0.8;
        public double min_step_fraction = 0.50;
        public CategoryUnlockNodes category_unlock_nodes = new CategoryUnlockNodes();
        public List<TrainableAttributeConfig> trainable_attributes = defaultAttributes();

        private static List<TrainableAttributeConfig> defaultAttributes() {
            List<TrainableAttributeConfig> list = new ArrayList<>();
            list.add(new TrainableAttributeConfig(
                    "minecraft:generic.max_health", 2.0, 5, 5, 1000,
                    Map.of("defense", 2), "player_highest_base", 40.0, 0.0));
            list.add(new TrainableAttributeConfig(
                    "minecraft:generic.armor", 1.0, 25, 25, 1000,
                    Map.of("defense", 4, "special", 3), "player_highest_total", 4.0, 0.0));
            list.add(new TrainableAttributeConfig(
                    "minecraft:generic.attack_damage", 1.0, 30, 30, 1000,
                    Map.of("attack", 5), "player_highest_base", 8.0, 0.0));
            list.add(new TrainableAttributeConfig(
                    "minecraft:generic.movement_speed", 0.01, 80, 80, 1000,
                    Map.of("special", 10), "player_highest_base", 0.38, 0.0));
            list.add(new TrainableAttributeConfig(
                    "minecraft:generic.flying_speed", 0.01, 80, 80, 1000,
                    Map.of("special", 10), "player_highest_base", 0.48, 0.0, true));
            return list;
        }
    }

    public static final class CategoryUnlockNodes {
        public String mode = "single_node"; // "single_node" | "per_tier"
        public Map<String, Integer> single_unlock_threshold = new LinkedHashMap<>(Map.of(
                "defense", 24,
                "attack", 20,
                "special", 20
        ));
        public Map<String, List<Integer>> tier_unlock_thresholds = new LinkedHashMap<>(Map.of(
                "defense", new ArrayList<>(List.of(24, 60, 96)),
                "attack", new ArrayList<>(List.of(20, 50, 80)),
                "special", new ArrayList<>(List.of(20, 50, 80))
        ));

        public int requiredWeight(String category, int targetTier) {
            if ("per_tier".equalsIgnoreCase(mode)) {
                List<Integer> list = tier_unlock_thresholds.get(category);
                if (list == null || list.isEmpty()) return 0;
                int idx = Math.max(0, Math.min(list.size() - 1, targetTier - 1));
                return list.get(idx);
            }
            return single_unlock_threshold.getOrDefault(category, 0);
        }

        public int maxWeight(String category) {
            if ("per_tier".equalsIgnoreCase(mode)) {
                List<Integer> list = tier_unlock_thresholds.get(category);
                if (list == null || list.isEmpty()) return 0;
                int max = 0;
                for (Integer v : list) {
                    if (v != null && v > max) max = v;
                }
                return max;
            }
            return Math.max(0, single_unlock_threshold.getOrDefault(category, 0));
        }
    }

    public static final class TrainableAttributeConfig {
        public String attribute;
        public double step;
        public int xp_base_cost;
        public int xp_cost_increment;
        public int max_xp_per_step;
        public Map<String, Integer> category_weights = new LinkedHashMap<>();
        public String cap_source = "player_highest_base"; // "player_highest_base" | "player_highest_total" | "absolute_ceiling"
        public double min_cap_floor = 0.0;
        public double absolute_ceiling = 0.0;
        public boolean require_existing_attribute = false;

        public TrainableAttributeConfig() {}

        public TrainableAttributeConfig(String attribute, double step, int xpBaseCost, int xpCostIncrement,
                                        int maxXpPerStep, Map<String, Integer> categoryWeights,
                                        String capSource, double minCapFloor, double absoluteCeiling) {
            this(attribute, step, xpBaseCost, xpCostIncrement, maxXpPerStep, categoryWeights,
                    capSource, minCapFloor, absoluteCeiling, false);
        }

        public TrainableAttributeConfig(String attribute, double step, int xpBaseCost, int xpCostIncrement,
                                        int maxXpPerStep, Map<String, Integer> categoryWeights,
                                        String capSource, double minCapFloor, double absoluteCeiling,
                                        boolean requireExistingAttribute) {
            this.attribute = attribute;
            this.step = step;
            this.xp_base_cost = xpBaseCost;
            this.xp_cost_increment = xpCostIncrement;
            this.max_xp_per_step = maxXpPerStep;
            this.category_weights = new LinkedHashMap<>(categoryWeights);
            this.cap_source = capSource;
            this.min_cap_floor = minCapFloor;
            this.absolute_ceiling = absoluteCeiling;
            this.require_existing_attribute = requireExistingAttribute;
        }

        public int fullStepXp(int stepNumber) {
            int n = Math.max(1, stepNumber);
            long raw = (long) xp_base_cost + (long) xp_cost_increment * (n - 1);
            return (int) Math.min(Math.max(1, max_xp_per_step), Math.max(1, raw));
        }
    }

    public static final class AbsorptionShieldConfig {
        public double flat_amount = 1.0;
        public double max_health_fraction = 0.01;
        public int[] pulse_interval_ticks = {50, 35, 25};
    }

    public static final class ArmorToToughnessConfig {
        public double[] ratios = {0.50, 0.85, 1.25};
        public double[] break_cooldown_seconds = {18.0, 15.0, 12.0};
        public double out_of_combat_refill_seconds = 8.0;
        public int regen_interval_ticks = 20;
        public double regen_amount = 1.0;
    }

    public static final class NineLinkedRingsConfig {
        public int max_rings = 9;
        public double[] eff_hp_ratios = {0.16, 0.13, 0.105};
        public double raw_hp_floor_ratio = 0.08;
        public double out_of_combat_delay_seconds = 9.0;
        public double out_of_combat_regen_seconds = 1.5;
        public double[] combat_regen_seconds = {11.0, 8.8, 6.4};
        public int resistance_duration_ticks = 40;
        public int max_resistance_level = 5;
    }

    public static final class AutoDefensiveCounterConfig {
        public double charge_seconds = 3.0;
        public double[] cooldown_seconds = {11.0, 9.0, 7.0};
        public double no_target_refund_ratio = 0.60;
        public double armor_ignore_ratio = 0.75;
        public double[] charge_base_mult = {0.35, 0.48, 0.65};
        public double[] charge_armor_scale = {0.045, 0.065, 0.085};
        public double[] hit_armor_scale = {0.11, 0.15, 0.22};
        public double toughness_weight = 0.5;
        public boolean enable_attack_anchor_cap = true;
        public double[] attack_anchor_multipliers = {2.0, 2.8, 3.6};
    }

    public static final class ShortBurstDetonationConfig {
        public double record_seconds = 4.0;
        public double[] burst_ratios = {1.15, 1.70, 2.30};
        public double[] cooldown_seconds = {14.0, 12.0, 10.0};
        public double[] cdr_per_hit_seconds = {0.6, 0.8, 1.0};
        public int cdr_icd_ticks = 20;
    }

    public static final class OverflowArmorPenetrationConfig {
        public double[] pen_ratios = {0.25, 0.45, 0.70};
        public double low_armor_threshold = 10.0;
        public double[] overflow_bonus_mult = {0.14, 0.18, 0.22};
    }

    public static final class LifestealConfig {
        public double[] ratios = {0.15, 0.25, 0.35};
        public double trait_proc_efficiency = 0.40;
    }

    public static final class MovementSpeedPercentConfig {
        public double[] tiers = {0.05, 0.10, 0.15};
        public double[] step_height_bonus = {1.0, 2.0, 3.0};
        public boolean immune_fall_damage = true;
        public double same_source_hard_cap = 0.20;
        public double final_speed_soft_cap = 0.45;
    }

    public static final class FollowRangeBonusConfig {
        public double[] flat_blocks = {2.0, 4.0, 6.0};
        public double final_hard_cap = 22.0;
    }

    public static final class ThouShaltNotDieConfig {
        public int[] max_charges = {1, 2, 3};
        public long charge_cooldown_ticks = 24000L;
        public double survive_health = 1.0;
    }

    public double computeEffectiveHp(double maxHp) {
        return system.hp_soft_cap != null ? system.hp_soft_cap.computeEffectiveHp(maxHp) : Math.max(0.0, maxHp);
    }

    public boolean isEntityBlacklisted(String entityTypeId) {
        if (entityTypeId == null || entityTypeId.isEmpty() || system == null || system.entity_blacklist == null) {
            return false;
        }
        String normalized = entityTypeId.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = normalized.indexOf(':');
        String namespace = colon > 0 ? normalized.substring(0, colon) : "";
        for (String rawRule : system.entity_blacklist) {
            if (rawRule == null) continue;
            String rule = rawRule.trim().toLowerCase(java.util.Locale.ROOT);
            if (rule.isEmpty()) continue;
            if (rule.equals("*") || rule.equals("*:*")) return true;
            if (rule.endsWith(":*")) {
                String ruleNs = rule.substring(0, rule.length() - 2);
                if (!namespace.isEmpty() && namespace.equals(ruleNs)) {
                    return true;
                }
            } else if (rule.equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    public static double pickTier(double[] values, int tier) {
        if (values == null || values.length == 0) return 0.0;
        int idx = Math.max(0, Math.min(values.length - 1, tier - 1));
        return values[idx];
    }

    public static int pickTier(int[] values, int tier) {
        if (values == null || values.length == 0) return 0;
        int idx = Math.max(0, Math.min(values.length - 1, tier - 1));
        return values[idx];
    }
}
