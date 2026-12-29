package com.whidte.trulybattlebuddiesforever;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.training.ExactXpUtil;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;

public final class TrainingFormulaSmokeTest {
    public static void main(String[] args) {
        // 1. ExactXpUtil round-trip across levels 0..100
        for (int lvl = 0; lvl <= 100; lvl++) {
            int base = ExactXpUtil.xpForLevel(lvl);
            var lp = ExactXpUtil.levelAndProgressFromTotalXp(base);
            require(lp.level() == lvl, "Level mismatch at " + lvl + " got " + lp.level());
            int bar = ExactXpUtil.xpBarCap(lvl);
            int half = ExactXpUtil.totalXpFromLevelAndProgress(lvl, 0.5f);
            require(half >= base && half <= base + bar, "Half progress out of bounds at " + lvl);
        }

        // 2. cap_ratio = 0.8 + min_cap_floor (40/4/8)
        TraitConfig cfg = new TraitConfig();
        require(Math.abs(cfg.attribute_training.cap_ratio - 0.8) < 1e-9, "Default cap_ratio must be 0.8");
        var hpAttr = find(cfg, "minecraft:generic.max_health");
        var armorAttr = find(cfg, "minecraft:generic.armor");
        var atkAttr = find(cfg, "minecraft:generic.attack_damage");
        var spdAttr = find(cfg, "minecraft:generic.movement_speed");

        require(Math.abs(TraitMath.effectiveCap(cfg, hpAttr, 20.0) - 40.0) < 1e-6, "HP floor 40");
        require(Math.abs(TraitMath.effectiveCap(cfg, hpAttr, 100.0) - 80.0) < 1e-6, "HP highWater 100 * 0.8 = 80");
        require(Math.abs(TraitMath.effectiveCap(cfg, armorAttr, 0.0) - 4.0) < 1e-6, "Armor floor 4");
        require(Math.abs(TraitMath.effectiveCap(cfg, atkAttr, 4.0) - 8.0) < 1e-6, "Atk floor 8");
        require(Math.abs(TraitMath.effectiveCap(cfg, spdAttr, 0.30) - 0.38) < 1e-6, "Speed floor 0.38");
        require(Math.abs(TraitMath.effectiveCap(cfg, spdAttr, 0.60) - 0.48) < 1e-6, "Speed highWater 0.60 * 0.8 = 0.48");
        require(Math.abs(TraitMath.effectiveCap(cfg, spdAttr, 0.99) - 0.792) < 1e-6, "Speed highWater 0.99 * 0.8 = 0.792");

        // 3. min_step_fraction = 0.50 clamp + proportional XP
        // 0.308 + 7 * 0.01 = 0.378 -> rem = 0.002 < 0.005 -> MAX
        var blocked = TraitMath.computeTrainingStep(cfg, spdAttr, 0.308, 0.07, 7, 0.38);
        require(!blocked.allowed() && blocked.cappedAfter(), "0.002 rem should be blocked");

        // 0.308 + 0.066 = 0.374 -> rem = 0.006 >= 0.005 -> allowed, clamped to 0.006, 60% XP
        var clamped = TraitMath.computeTrainingStep(cfg, spdAttr, 0.308, 0.066, 6, 0.38);
        require(clamped.allowed(), "0.006 rem should be allowed");
        require(Math.abs(clamped.actualGain() - 0.006) < 1e-6, "Gain must clamp to 0.006");
        int full7 = spdAttr.fullStepXp(7);
        require(clamped.xpCost() == Math.max(1, (int) Math.round(full7 * 0.6)), "XP must scale proportionally");

        // 4. Dual-weight armor: uncapped 5 steps -> 20 defense & 15 special; 7 steps -> clamped at 24 defense & 20 special
        PetTraitData data = new PetTraitData();
        data.trainedSteps.put("minecraft:generic.armor", 5);
        require(data.getCategoryWeight("defense", cfg) == 20, "5 armor -> 20 defense");
        require(data.getCategoryWeight("special", cfg) == 15, "5 armor -> 15 special");
        data.trainedSteps.put("minecraft:generic.armor", 7);
        require(data.getCategoryWeight("defense", cfg) == 24, "7 armor -> clamped at 24 defense");
        require(data.getCategoryWeight("special", cfg) == 20, "7 armor -> clamped at 20 special");

        // 5. High-base pet blocked at cap (0 weight)
        var strongBlocked = TraitMath.computeTrainingStep(cfg, hpAttr, 120.0, 0.0, 0, 80.0);
        require(!strongBlocked.allowed(), "Strong pet above cap must be blocked");

        System.out.println("TrainingFormulaSmokeTest: passed");
    }

    private static TraitConfig.TrainableAttributeConfig find(TraitConfig cfg, String id) {
        return cfg.attribute_training.trainable_attributes.stream()
                .filter(a -> id.equals(a.attribute)).findFirst().orElseThrow();
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
