package com.whidte.trulybattlebuddiesforever;

import com.google.gson.JsonParser;
import com.whidte.trulybattlebuddiesforever.combat.CustomTraitEffectEngine;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import net.minecraft.nbt.CompoundTag;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.training.PetAttributeModifierApplier;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

public final class TraitCombatMathSmokeTest {
    public static void main(String[] args) {
        TraitConfig cfg = new TraitConfig();

        // 1. Uncapped armor -> toughness (no 16/20 hard cap)
        double tough = TraitMath.computeArmorToToughness(cfg, 3, 40.0);
        require(Math.abs(tough - 50.0) < 1e-6, "40 armor * 1.25 = 50 toughness (uncapped)");

        // 1b. armor_to_toughness shield sync, break cooldown (18/15/12s) & OOC refill (8s)
        require(TraitMath.computeToughnessBreakCooldownTicks(cfg, 1) == 360, "Tier 1 break CD must be 18s (360t)");
        require(TraitMath.computeToughnessBreakCooldownTicks(cfg, 2) == 300, "Tier 2 break CD must be 15s (300t)");
        require(TraitMath.computeToughnessBreakCooldownTicks(cfg, 3) == 240, "Tier 3 break CD must be 12s (240t)");
        require(Math.abs(cfg.armor_to_toughness.out_of_combat_refill_seconds - 8.0) < 1e-6, "OOC refill must be 8s");

        TraitConfig legacyCfg = TraitConfigManager.fromJson("{\"armor_to_toughness\":{\"ratios\":[0.5,0.85,1.25]}}");
        require(TraitMath.computeToughnessBreakCooldownTicks(legacyCfg, 1) == 360
                && TraitMath.computeToughnessBreakCooldownTicks(legacyCfg, 2) == 300
                && TraitMath.computeToughnessBreakCooldownTicks(legacyCfg, 3) == 240,
                "Legacy JSON missing break_cooldown_seconds must default to 18/15/12s");
        require(Math.abs(legacyCfg.armor_to_toughness.out_of_combat_refill_seconds - 8.0) < 1e-6,
                "Legacy JSON missing out_of_combat_refill_seconds must default to 8s");

        require(Math.abs(TraitMath.computeActiveToughnessShield(10.0, 0.0, 0) - 10.0) < 1e-6,
                "Full shield when undamaged and off CD");
        require(Math.abs(TraitMath.computeActiveToughnessShield(10.0, 3.5, 0) - 6.5) < 1e-6,
                "Active shield drops 1:1 with damage taken");
        require(TraitMath.computeActiveToughnessShield(50.0, 0.0, 10) == 0.0,
                "Active shield must be 0 while on break CD even if maxShield rises");
        require(Math.abs(TraitMath.computeActiveToughnessShield(10.0, 6.0, 0) - 4.0) < 1e-6,
                "Preserved damageTaken prevents armor drop/re-equip combat heal exploit");

        var ts1 = TraitMath.applyToughnessShieldConsumption(10.0, 0.0, 3.5);
        require(!ts1.brokeShield() && Math.abs(ts1.remainingShield() - 6.5) < 1e-6
                && Math.abs(ts1.newDamageTaken() - 3.5) < 1e-6,
                "Partial hit reduces shield 1:1 without breaking");
        var ts2 = TraitMath.applyToughnessShieldConsumption(ts1.remainingShield(), ts1.newDamageTaken(), 10.0);
        require(ts2.brokeShield() && ts2.remainingShield() == 0.0
                && Math.abs(ts2.newDamageTaken() - 10.0) < 1e-6,
                "Depleting hit (even with external hearts) zeros shield and breaks");
        var ts3 = TraitMath.applyToughnessShieldConsumption(ts2.remainingShield(), ts2.newDamageTaken(), 4.0);
        require(!ts3.brokeShield() && ts3.remainingShield() == 0.0
                && Math.abs(ts3.newDamageTaken() - 10.0) < 1e-6,
                "Hits while already broken must not re-break or accumulate beyond pool");

        PetTraitData tData = new PetTraitData();
        tData.toughnessShieldBreakCooldownTicks = 240;
        tData.toughnessShieldDamageTaken = 6.5;
        tData.toughnessShieldApplied = 3.5;
        CompoundTag saved = tData.save();
        PetTraitData loaded = PetTraitData.load(saved);
        require(loaded.toughnessShieldBreakCooldownTicks == 240
                && Math.abs(loaded.toughnessShieldDamageTaken - 6.5) < 1e-6
                && Math.abs(loaded.toughnessShieldApplied - 3.5) < 1e-6,
                "Toughness shield state must round-trip through NBT");
        loaded.tickBackgroundCooldowns();
        require(loaded.toughnessShieldBreakCooldownTicks == 239,
                "tickBackgroundCooldowns must decrement toughnessShieldBreakCooldownTicks");

        PetTraitData.RuntimeState oocRt = new PetTraitData.RuntimeState();
        loaded.lastCombatGameTick = 100L;
        oocRt.ticksSinceLastHurt = 159;
        require(!loaded.isOutOfCombatFor(300L, oocRt, 8.0), "Not OOC when ticksSinceLastHurt < 160");
        oocRt.ticksSinceLastHurt = 160;
        require(!loaded.isOutOfCombatFor(259L, oocRt, 8.0), "Not OOC when now - lastCombat < 160");
        require(loaded.isOutOfCombatFor(260L, oocRt, 8.0), "OOC when both timers >= 160");

        // 1b-regen. armor_to_toughness periodic regen (+1.0 every 20 ticks while unbroken & below cap)
        require(cfg.armor_to_toughness.regen_interval_ticks == 20, "Default regen_interval_ticks must be 20");
        require(Math.abs(cfg.armor_to_toughness.regen_amount - 1.0) < 1e-6, "Default regen_amount must be 1.0");
        require(legacyCfg.armor_to_toughness.regen_interval_ticks == 20
                && Math.abs(legacyCfg.armor_to_toughness.regen_amount - 1.0) < 1e-6,
                "Legacy armor_to_toughness JSON must default regen_interval_ticks=20, regen_amount=1.0");

        int ticks = 0;
        double dmgTaken = 3.5;
        for (int i = 1; i <= 19; i++) {
            var r = TraitMath.tickToughnessShieldRegen(cfg, 10.0, dmgTaken, 0, ticks);
            require(!r.regenerated() && Math.abs(r.newDamageTaken() - 3.5) < 1e-6 && r.newRegenTicks() == i,
                    "Tick " + i + " must not regen shield yet");
            ticks = r.newRegenTicks();
        }
        var r20 = TraitMath.tickToughnessShieldRegen(cfg, 10.0, dmgTaken, 0, ticks);
        require(r20.regenerated() && Math.abs(r20.newDamageTaken() - 2.5) < 1e-6 && r20.newRegenTicks() == 0,
                "Tick 20 must regen 1.0 shield (damageTaken 3.5 -> 2.5) and reset timer");
        require(Math.abs(TraitMath.computeActiveToughnessShield(10.0, r20.newDamageTaken(), 0) - 7.5) < 1e-6,
                "Active shield & toughness must rise from 6.5 to 7.5 after regen");

        // Non-breaking damage mid-cycle preserves timer and heals on tick 20
        var rMid = TraitMath.tickToughnessShieldRegen(cfg, 10.0, 5.0, 0, 19);
        require(rMid.regenerated() && Math.abs(rMid.newDamageTaken() - 4.0) < 1e-6 && rMid.newRegenTicks() == 0,
                "Mid-cycle non-breaking hit must keep timer and regen on tick 20");

        // Partial remainder clamps cleanly to 0.0 (never exceeds cap)
        var rClamp = TraitMath.tickToughnessShieldRegen(cfg, 10.0, 0.4, 0, 19);
        require(rClamp.regenerated() && rClamp.newDamageTaken() == 0.0 && rClamp.newRegenTicks() == 0,
                "Partial remainder must clamp damageTaken to 0.0");

        // Full shield does not tick timer
        var rFull = TraitMath.tickToughnessShieldRegen(cfg, 10.0, 0.0, 0, 12);
        require(!rFull.regenerated() && rFull.newRegenTicks() == 0,
                "Full shield must reset regen timer to 0");

        // Break cooldown blocks regen and resets timer
        var rCd = TraitMath.tickToughnessShieldRegen(cfg, 10.0, 10.0, 100, 15);
        require(!rCd.regenerated() && Math.abs(rCd.newDamageTaken() - 10.0) < 1e-6 && rCd.newRegenTicks() == 0,
                "Break cooldown must block regen and reset timer to 0");

        // Temporary armor drop making active shield 0 blocks regen and resets timer
        var rZeroActive = TraitMath.tickToughnessShieldRegen(cfg, 4.0, 5.0, 0, 15);
        require(!rZeroActive.regenerated() && Math.abs(rZeroActive.newDamageTaken() - 5.0) < 1e-6
                && rZeroActive.newRegenTicks() == 0,
                "Armor drop leaving active shield at 0 must block regen and reset timer");

        // regen_amount = 0 disables regen cleanly
        TraitConfig zeroRegenCfg = new TraitConfig();
        zeroRegenCfg.armor_to_toughness.regen_amount = 0.0;
        var rDisabled = TraitMath.tickToughnessShieldRegen(zeroRegenCfg, 10.0, 3.5, 0, 19);
        require(!rDisabled.regenerated() && rDisabled.newRegenTicks() == 0,
                "regen_amount=0 must disable periodic regen");

        // Unequip resets runtime regen timer
        oocRt.toughnessShieldRegenTicks = 14;
        loaded.onUnequipTrait("trulybattlebuddiesforever:armor_to_toughness", oocRt);
        require(oocRt.toughnessShieldRegenTicks == 0,
                "Unequipping armor_to_toughness must reset toughnessShieldRegenTicks");

        // 1c. Persistent Regeneration (Scheme B: 1 + 1% effective HP every 50/35/25t, offline catch-up)
        require(Math.abs(cfg.absorption_shield.flat_amount - 1.0) < 1e-6, "Regen flat_amount must be 1.0");
        require(Math.abs(cfg.absorption_shield.max_health_fraction - 0.01) < 1e-6, "Regen max_health_fraction must be 0.01");
        require(TraitMath.computePersistentRegenIntervalTicks(cfg, 1) == 50, "Regen T1 interval must be 50t");
        require(TraitMath.computePersistentRegenIntervalTicks(cfg, 2) == 35, "Regen T2 interval must be 35t");
        require(TraitMath.computePersistentRegenIntervalTicks(cfg, 3) == 25, "Regen T3 interval must be 25t");

        TraitConfig legacyRegenCfg = TraitConfigManager.fromJson("{\"absorption_shield\":{\"hp_ratios\":[0.1,0.15,0.25]}}");
        require(Math.abs(legacyRegenCfg.absorption_shield.flat_amount - 1.0) < 1e-6
                && Math.abs(legacyRegenCfg.absorption_shield.max_health_fraction - 0.01) < 1e-6
                && TraitMath.computePersistentRegenIntervalTicks(legacyRegenCfg, 1) == 50
                && TraitMath.computePersistentRegenIntervalTicks(legacyRegenCfg, 2) == 35
                && TraitMath.computePersistentRegenIntervalTicks(legacyRegenCfg, 3) == 25,
                "Legacy absorption_shield JSON must default to Scheme B regen settings");

        require(Math.abs(TraitMath.computePersistentRegenPulseAmount(cfg, 20.0) - 1.2) < 1e-6,
                "20 HP regen pulse must be 1.2");
        require(Math.abs(TraitMath.computePersistentRegenPulseAmount(cfg, 60.0) - 1.6) < 1e-6,
                "60 HP regen pulse must be 1.6");
        require(Math.abs(TraitMath.computePersistentRegenPulseAmount(cfg, 160.0) - 1.95) < 1e-6,
                "160 HP (hEff=95) regen pulse must be 1.95");

        var rgInit = TraitMath.computeElapsedRegen(cfg, 3, 40.0, -1L, 500L);
        require(rgInit.pulses() == 0L && rgInit.nextPulseGameTick() == 500L,
                "Uninitialized anchor must initialize to now without healing");
        var rgSub = TraitMath.computeElapsedRegen(cfg, 3, 40.0, 1000L, 1024L);
        require(rgSub.pulses() == 0L && rgSub.nextPulseGameTick() == 1000L,
                "Sub-interval elapsed ticks must not fire a pulse");
        var rgCatchup = TraitMath.computeElapsedRegen(cfg, 3, 40.0, 1000L, 1210L);
        require(rgCatchup.pulses() == 8L
                && Math.abs(rgCatchup.healAmount() - 11.2) < 1e-6
                && rgCatchup.nextPulseGameTick() == 1200L,
                "Offline catch-up 1000->1210 at T3/40HP must heal 8 * 1.4 = 11.2 and advance anchor to 1200");
        var rgCap = TraitMath.computeElapsedRegen(cfg, 3, 40.0, 0L, 1_000_000L);
        require(Math.abs(rgCap.healAmount() - 40.0) < 1e-6,
                "Extreme offline elapsed regen must cap healAmount at maxHp");

        loaded.lastRegenGameTick = 12345L;
        PetTraitData regenReloaded = PetTraitData.load(loaded.save());
        require(regenReloaded.lastRegenGameTick == 12345L, "lastRegenGameTick must round-trip through NBT");

        // 2. Uncapped A_counter + RPG attack anchor cap toggle
        double dmgCapped = TraitMath.computeCounterDamage(cfg, 3, 200.0, 5, 50.0, 40.0, 10.0);
        require(Math.abs(dmgCapped - 36.0) < 1e-6, "RPG attack anchor cap = 10 * 3.6 = 36");
        cfg.auto_defensive_counter.enable_attack_anchor_cap = false;
        double dmgRaw = TraitMath.computeCounterDamage(cfg, 3, 200.0, 5, 50.0, 40.0, 10.0);
        require(dmgRaw > 1000.0, "Uncapped raw counter damage must exceed anchor cap");

        // 3. Uncapped lifesteal + overflow kill clamp + 0.40 proc efficiency
        double healNormal = TraitMath.computeLifestealHeal(cfg, 3, 1000.0, 1000.0, false);
        require(Math.abs(healNormal - 350.0) < 1e-6, "Uncapped lifesteal 1000 * 0.35 = 350");
        double healOverkill = TraitMath.computeLifestealHeal(cfg, 3, 100.0, 1.0, false);
        require(Math.abs(healOverkill - 0.35) < 1e-6, "Overkill lifesteal clamped to preHitHp=1");
        double healProc = TraitMath.computeLifestealHeal(cfg, 3, 100.0, 100.0, true);
        require(Math.abs(healProc - 14.0) < 1e-6, "Proc lifesteal = 100 * 0.35 * 0.40 = 14");

        // 4. Nine-linked rings Resistance stacking capped at V (amplifier 4)
        require(TraitMath.nextRingResistanceAmplifier(-1, false, 5) == 0, "First ring break -> Res I");
        require(TraitMath.nextRingResistanceAmplifier(0, true, 5) == 1, "Second ring break -> Res II");
        require(TraitMath.nextRingResistanceAmplifier(3, true, 5) == 4, "Fifth ring break -> Res V");
        require(TraitMath.nextRingResistanceAmplifier(4, true, 5) == 4, "Sixth ring break stays Res V");

        // 4b. Nine-linked rings cumulative effective-HP threshold & truncation
        double t20_1 = TraitMath.computeRingThreshold(cfg, 1, 20.0);
        double t20_2 = TraitMath.computeRingThreshold(cfg, 2, 20.0);
        double t20_3 = TraitMath.computeRingThreshold(cfg, 3, 20.0);
        require(t20_1 > t20_2 && t20_2 > t20_3, "20HP ring threshold must strictly decrease with tier");
        require(Math.abs(t20_1 - 3.2) < 1e-6 && Math.abs(t20_2 - 2.6) < 1e-6 && Math.abs(t20_3 - 2.1) < 1e-6,
                "20HP ring thresholds must match 16%/13%/10.5%");

        double t40_1 = TraitMath.computeRingThreshold(cfg, 1, 40.0);
        double t40_2 = TraitMath.computeRingThreshold(cfg, 2, 40.0);
        double t40_3 = TraitMath.computeRingThreshold(cfg, 3, 40.0);
        require(Math.abs(t40_1 - 6.4) < 1e-6 && Math.abs(t40_2 - 5.2) < 1e-6 && Math.abs(t40_3 - 4.2) < 1e-6,
                "40HP ring thresholds must match 16%/13%/10.5%");

        // Chip hits accumulate, then causing hit is truncated exactly at remaining threshold
        var r1 = TraitMath.applyNineLinkedRingHit(2.0f, 0.0, 6.4);
        require(!r1.brokeRing() && Math.abs(r1.finalDamage() - 2.0f) < 1e-5 && Math.abs(r1.newAccumulated() - 2.0) < 1e-5,
                "Chip hit 1 accumulates to 2.0");
        var r2 = TraitMath.applyNineLinkedRingHit(3.0f, r1.newAccumulated(), 6.4);
        require(!r2.brokeRing() && Math.abs(r2.finalDamage() - 3.0f) < 1e-5 && Math.abs(r2.newAccumulated() - 5.0) < 1e-5,
                "Chip hit 2 accumulates to 5.0");
        var r3 = TraitMath.applyNineLinkedRingHit(5.0f, r2.newAccumulated(), 6.4);
        require(r3.brokeRing() && Math.abs(r3.finalDamage() - 1.4f) < 1e-4 && Math.abs(r3.newAccumulated()) < 1e-6,
                "Causing hit must be truncated to remaining 1.4 and reset accum");

        // Huge single hit clamps to full threshold
        var rHuge = TraitMath.applyNineLinkedRingHit(50.0f, 0.0, 6.4);
        require(rHuge.brokeRing() && Math.abs(rHuge.finalDamage() - 6.4f) < 1e-4 && Math.abs(rHuge.newAccumulated()) < 1e-6,
                "Huge single hit must clamp to 6.4");

        // Exact boundary triggers ring break
        var rExact1 = TraitMath.applyNineLinkedRingHit(3.2f, 0.0, 6.4);
        var rExact2 = TraitMath.applyNineLinkedRingHit(3.2f, rExact1.newAccumulated(), 6.4);
        require(!rExact1.brokeRing() && rExact2.brokeRing() && Math.abs(rExact2.finalDamage() - 3.2f) < 1e-4,
                "Exact boundary must trigger ring break");

        // Zero damage never breaks ring
        var rZero = TraitMath.applyNineLinkedRingHit(0.0f, 6.4, 6.4);
        require(!rZero.brokeRing() && rZero.finalDamage() == 0.0f, "Zero damage must not break ring");

        // 5. Speed percent 0.20 / 0.45 soft cap & step height bonus (+1/+2/+3)
        require(Math.abs(TraitMath.computeEffectiveSpeedPercent(cfg, 3, 0.38) - 0.15) < 1e-6, "0.38 * 1.15 = 0.437 <= 0.45");
        double clampedSpd = TraitMath.computeEffectiveSpeedPercent(cfg, 3, 0.42);
        require(Math.abs(0.42 * (1.0 + clampedSpd) - 0.45) < 1e-6, "Speed soft cap at 0.45");
        require(TraitMath.computeStepHeightBonus(cfg, 0) == 0.0, "Tier 0 step height bonus must be 0");
        require(Math.abs(TraitMath.computeStepHeightBonus(cfg, 1) - 1.0) < 1e-6, "Tier 1 step height bonus must be 1");
        require(Math.abs(TraitMath.computeStepHeightBonus(cfg, 2) - 2.0) < 1e-6, "Tier 2 step height bonus must be 2");
        require(Math.abs(TraitMath.computeStepHeightBonus(cfg, 3) - 3.0) < 1e-6, "Tier 3 step height bonus must be 3");
        require(TraitMath.computeEffectiveFlyingSpeedPercent(cfg, 0) == 0.0, "Tier 0 flying speed must be 0");
        require(Math.abs(TraitMath.computeEffectiveFlyingSpeedPercent(cfg, 1) - 0.05) < 1e-6, "Tier 1 flying speed must be 5%");
        require(Math.abs(TraitMath.computeEffectiveFlyingSpeedPercent(cfg, 2) - 0.10) < 1e-6, "Tier 2 flying speed must be 10%");
        require(Math.abs(TraitMath.computeEffectiveFlyingSpeedPercent(cfg, 3) - 0.15) < 1e-6, "Tier 3 flying speed must be 15%");
        TraitConfig legacySpeedCfg = TraitConfigManager.fromJson("{\"movement_speed_percent\":{\"tiers\":[0.05,0.1,0.15]}}");
        require(Math.abs(TraitMath.computeStepHeightBonus(legacySpeedCfg, 1) - 1.0) < 1e-6
                && Math.abs(TraitMath.computeStepHeightBonus(legacySpeedCfg, 2) - 2.0) < 1e-6
                && Math.abs(TraitMath.computeStepHeightBonus(legacySpeedCfg, 3) - 3.0) < 1e-6,
                "Legacy movement_speed_percent JSON must default step_height_bonus to 1/2/3");

        // 6. Follow range hard cap 22.0
        require(Math.abs(TraitMath.computeEffectiveFollowRangeBonus(cfg, 3, 16.0) - 6.0) < 1e-6, "16 + 6 = 22");
        require(Math.abs(TraitMath.computeEffectiveFollowRangeBonus(cfg, 3, 20.0) - 2.0) < 1e-6, "20 + 2 = 22");
        require(Math.abs(TraitMath.computeEffectiveFollowRangeBonus(cfg, 3, 25.0) - 0.0) < 1e-6, "25 + 0");

        // 7. Anti-exploit unequip preserves cooldown & clears active charge
        PetTraitData data = new PetTraitData();
        PetTraitData.RuntimeState rt = new PetTraitData.RuntimeState();
        data.counterCooldownTicks = 120;
        rt.accumulatedCharge = 50.0;
        rt.counterState = PetTraitData.CounterState.CHARGING;
        data.onUnequipTrait("trulybattlebuddiesforever:auto_defensive_counter", rt);
        require(rt.accumulatedCharge == 0.0 && data.counterCooldownTicks == 120,
                "Unequip clears charge and preserves cooldown");
        require(rt.counterState == PetTraitData.CounterState.COOLDOWN, "State must stay COOLDOWN");

        // 8. Short burst detonation: 115% / 170% / 230% total attack damage on 14s / 12s / 10s CD
        require(Math.abs(TraitMath.computeBurstDamage(cfg, 1, 10.0) - 11.5) < 1e-6, "Burst T1 = 115% attack");
        require(Math.abs(TraitMath.computeBurstDamage(cfg, 2, 10.0) - 17.0) < 1e-6, "Burst T2 = 170% attack");
        require(Math.abs(TraitMath.computeBurstDamage(cfg, 3, 10.0) - 23.0) < 1e-6, "Burst T3 = 230% attack");

        // 9. Entity blacklist exact ID & namespace wildcard matching
        require(cfg.isEntityBlacklisted("modulargolems:metal_golem"), "modulargolems:* must match metal_golem");
        require(cfg.isEntityBlacklisted("MODULARGOLEMS:humanoid_golem"), "Blacklist matching must be case-insensitive");
        require(cfg.isEntityBlacklisted("touhou_little_maid:maid"), "Exact ID touhou_little_maid:maid must match");
        require(!cfg.isEntityBlacklisted("touhou_little_maid:fairy"), "Non-matching entity in same namespace must not match");
        require(!cfg.isEntityBlacklisted("minecraft:wolf"), "Normal vanilla wolf must not be blacklisted");

        // 10. Datapack custom trait JSON parsing + network round-trip + auto metric
        String customJson = "{\"id\":\"mypack:flame_fang\",\"category\":\"attack\",\"icon\":\"item:minecraft:blaze_powder\","
                + "\"maxTier\":3,\"displayName\":\"烈焰獠牙\",\"description\":\"攻击点燃并造成额外伤害\","
                + "\"effects\":[{\"type\":\"on_attack_bonus_damage\",\"amounts\":[3,6,10],\"setFireSeconds\":4,\"armorIgnoreRatio\":0.5}],"
                + "\"upgradeCosts\":{\"1\":[{\"item\":\"minecraft:blaze_powder\",\"count\":4}]}}";
        PetTraitDefinition parsed = PetTraitDefinition.fromJson("mypack:flame_fang", JsonParser.parseString(customJson).getAsJsonObject());
        PetTraitDefinition roundTripped = PetTraitDefinition.fromJson("", parsed.toJson());
        require("烈焰獠牙".equals(roundTripped.displayName()), "Custom displayName must round-trip");
        require(roundTripped.effects().size() == 1, "Custom effects list must round-trip");
        require(Math.abs(roundTripped.effects().get(0).pickAmount(2, 0.0) - 6.0) < 1e-6, "Tier 2 bonus dmg must be 6");
        require(roundTripped.effects().get(0).setFireSeconds() == 4, "setFireSeconds must round-trip");
        require("+10".equals(CustomTraitEffectEngine.buildAutoMetric(roundTripped, 3)), "Auto metric for T3 must be +10");

        // 11. Thou Shalt Not Die charge math (dayTime recovery, multi-day catch-up, pause, NBT round-trip)
        require(TraitMath.computeDeathSaveMaxCharges(cfg, 0) == 0, "T0 max charges = 0");
        require(TraitMath.computeDeathSaveMaxCharges(cfg, 1) == 1, "T1 max charges = 1");
        require(TraitMath.computeDeathSaveMaxCharges(cfg, 2) == 2, "T2 max charges = 2");
        require(TraitMath.computeDeathSaveMaxCharges(cfg, 3) == 3, "T3 max charges = 3");
        require(TraitMath.computeDeathSaveCooldownTicks(cfg) == 24000L, "Default cooldown = 24000t (1 day)");

        var dsInit = TraitMath.computeDeathSaveChargeUpdate(cfg, 3, -1, 0L, -1L, 1000L);
        require(dsInit.charges() == 3 && dsInit.accumTicks() == 0L && dsInit.lastDayTime() == -1L,
                "Uninitialized charges start full");

        var dsNoTickChurn = TraitMath.computeDeathSaveChargeUpdate(cfg, 3, 1, 0L, 1000L, 10000L);
        require(!dsNoTickChurn.changed() && dsNoTickChurn.charges() == 1 && dsNoTickChurn.lastDayTime() == 1000L,
                "Sub-day elapsed must not mark dirty");

        var dsOneDay = TraitMath.computeDeathSaveChargeUpdate(cfg, 3, 1, 0L, 1000L, 26000L);
        require(dsOneDay.changed() && dsOneDay.charges() == 2 && dsOneDay.accumTicks() == 1000L && dsOneDay.lastDayTime() == 26000L,
                "25000t elapsed must restore 1 charge and carry 1000t remainder");

        var dsCap = TraitMath.computeDeathSaveChargeUpdate(cfg, 3, 0, 5000L, 1000L, 100000L);
        require(dsCap.changed() && dsCap.charges() == 3 && dsCap.accumTicks() == 0L && dsCap.lastDayTime() == -1L,
                "Multi-day elapsed must cap at maxCharges and clear anchor");

        var dsBack = TraitMath.computeDeathSaveChargeUpdate(cfg, 3, 1, 2000L, 10000L, 500L);
        require(dsBack.changed() && dsBack.charges() == 1 && dsBack.accumTicks() == 2000L && dsBack.lastDayTime() == 500L,
                "Backwards dayTime must reset anchor without losing accumTicks");

        long remEq = TraitMath.computeDeathSaveRemainingTicks(cfg, 3, 1, 2000L, 1000L, 5000L, true);
        require(remEq == 18000L, "Equipped remaining ticks = 24000 - (2000 + 4000) = 18000");
        long remPaused = TraitMath.computeDeathSaveRemainingTicks(cfg, 3, 1, 2000L, 1000L, 20000L, false);
        require(remPaused == 22000L, "Unequipped remaining ticks paused = 24000 - 2000 = 22000");

        PetTraitData dsData = new PetTraitData();
        dsData.deathSaveCharges = 2;
        dsData.deathSaveAccumTicks = 1234L;
        dsData.deathSaveLastDayTime = 56789L;
        PetTraitData dsLoaded = PetTraitData.load(dsData.save());
        require(dsLoaded.deathSaveCharges == 2
                && dsLoaded.deathSaveAccumTicks == 1234L
                && dsLoaded.deathSaveLastDayTime == 56789L,
                "Death save fields must round-trip through NBT");

        // 12. Persisted appliedCustomAttributes, mutationSeq & mergeFromNewerSnapshot
        PetTraitData liveMerge = new PetTraitData();
        liveMerge.mutationSeq = 2L;
        liveMerge.toughnessShieldApplied = 7.5;
        liveMerge.equippedTraits.put("attack", "mypack:custom_atk");
        liveMerge.appliedCustomAttributes.put("mod_old", "minecraft:generic.attack_damage");
        liveMerge.trainedSteps.put("minecraft:generic.max_health", 1);
        liveMerge.trainedBonus.put("minecraft:generic.max_health", 2.0);

        PetTraitData roundTrippedMerge = PetTraitData.load(liveMerge.save());
        require(roundTrippedMerge.mutationSeq == 2L
                && "minecraft:generic.attack_damage".equals(roundTrippedMerge.appliedCustomAttributes.get("mod_old")),
                "appliedCustomAttributes and mutationSeq must round-trip through NBT");

        PetTraitData olderSnap = new PetTraitData();
        olderSnap.mutationSeq = 2L;
        olderSnap.equippedTraits.clear();
        require(!liveMerge.mergeFromNewerSnapshot(olderSnap), "Equal mutationSeq snapshot must not overwrite live data");

        PetTraitData newerSnap = new PetTraitData();
        newerSnap.mutationSeq = 3L;
        newerSnap.appliedCustomAttributes.put("mod_snap", "minecraft:generic.armor");
        newerSnap.trainedSteps.put("minecraft:generic.max_health", 2);
        newerSnap.trainedBonus.put("minecraft:generic.max_health", 4.0);
        require(liveMerge.mergeFromNewerSnapshot(newerSnap), "Newer snapshot must merge into live data");
        require(liveMerge.mutationSeq == 3L && liveMerge.equippedTraits.isEmpty(),
                "Newer snapshot must update mutationSeq and equippedTraits");
        require(liveMerge.trainedSteps.get("minecraft:generic.max_health") == 2
                && Math.abs(liveMerge.trainedBonus.get("minecraft:generic.max_health") - 4.0) < 1e-6,
                "Newer snapshot must update training progress");
        require(Math.abs(liveMerge.toughnessShieldApplied - 7.5) < 1e-6,
                "mergeFromNewerSnapshot must preserve physical toughnessShieldApplied");
        require(liveMerge.appliedCustomAttributes.containsKey("mod_old")
                && liveMerge.appliedCustomAttributes.containsKey("mod_snap"),
                "mergeFromNewerSnapshot must union appliedCustomAttributes so stale modifiers get swept");

        // 13. PetTraitData.matchesEffect matches suffix & guards null/empty
        require(PetTraitData.matchesEffect("trulybattlebuddiesforever:absorption_shield", ":absorption_shield"),
                "matchesEffect must match built-in suffix");
        require(!PetTraitData.matchesEffect(null, ":absorption_shield"),
                "matchesEffect must return false for null traitId");
        require(!PetTraitData.matchesEffect("", ":absorption_shield"),
                "matchesEffect must return false for empty traitId");
        require(!PetTraitData.matchesEffect("mypack:unknown_trait", ":absorption_shield"),
                "matchesEffect must return false for non-matching unknown traitId");

        // 14. Offline training projection into client NBT (idempotency, delta HP heal, dead pet, multipliers)
        CompoundTag src = new CompoundTag();
        src.putFloat("Health", 20.0f);
        src.putFloat("MaxHealth", 20.0f);
        ListTag vanillaAttrs = new ListTag();
        CompoundTag mhAttr = new CompoundTag();
        mhAttr.putString("Name", "minecraft:generic.max_health");
        mhAttr.putDouble("Base", 20.0);
        vanillaAttrs.add(mhAttr);
        CompoundTag arAttr = new CompoundTag();
        arAttr.putString("Name", "minecraft:generic.armor");
        arAttr.putDouble("Base", 4.0);
        vanillaAttrs.add(arAttr);
        src.put("Attributes", vanillaAttrs);

        CompoundTag tbfAttrs = new CompoundTag();
        tbfAttrs.putDouble("max_health", 20.0);
        tbfAttrs.putDouble("armor", 4.0);
        src.put("TBF_Attributes", tbfAttrs);

        CompoundTag tbfDetails = new CompoundTag();
        CompoundTag mhDetail = new CompoundTag();
        mhDetail.putDouble("base", 20.0);
        tbfDetails.put("max_health", mhDetail);
        CompoundTag arDetail = new CompoundTag();
        arDetail.putDouble("base", 4.0);
        tbfDetails.put("armor", arDetail);
        src.put("TBF_AttributeDetails", tbfDetails);

        CompoundTag client = src.copy();
        PetTraitData offData = new PetTraitData();
        offData.trainedBonus.put("minecraft:generic.max_health", 4.0);
        offData.trainedBonus.put("minecraft:generic.armor", 2.0);
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(src, client, offData);
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(src, client, offData);

        require(Math.abs(src.getCompound("TBF_Attributes").getDouble("max_health") - 20.0) < 1e-6,
                "Source snapshot must not be mutated");
        require(Math.abs(client.getCompound("TBF_Attributes").getDouble("max_health") - 24.0) < 1e-6,
                "Projected max_health must be 24.0");
        require(Math.abs(client.getFloat("MaxHealth") - 24.0f) < 1e-4f
                && Math.abs(client.getFloat("Health") - 24.0f) < 1e-4f,
                "Projected MaxHealth and Health must rise to 24.0");
        require(Math.abs(client.getCompound("TBF_Attributes").getDouble("armor") - 6.0) < 1e-6,
                "Projected armor must be 6.0");
        ListTag mhMods = client.getCompound("TBF_AttributeDetails").getCompound("max_health")
                .getList("modifiers", Tag.TAG_COMPOUND);
        require(mhMods.size() == 1 && Math.abs(mhMods.getCompound(0).getDouble("amount") - 4.0) < 1e-6,
                "Repeated projection must be idempotent with 1 training modifier");

        // Hurt pet with already-applied 4.0 bonus: no free heal when unchanged, +2.0 when raised to 6.0
        CompoundTag hurtSrc = client.copy();
        hurtSrc.putFloat("Health", 10.0f);
        CompoundTag hurtClientSame = hurtSrc.copy();
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(hurtSrc, hurtClientSame, offData);
        require(Math.abs(hurtClientSame.getFloat("Health") - 10.0f) < 1e-4f,
                "Unchanged trained bonus must not grant free heal");
        offData.trainedBonus.put("minecraft:generic.max_health", 6.0);
        CompoundTag hurtClientUp = hurtSrc.copy();
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(hurtSrc, hurtClientUp, offData);
        require(Math.abs(hurtClientUp.getFloat("MaxHealth") - 26.0f) < 1e-4f
                && Math.abs(hurtClientUp.getFloat("Health") - 12.0f) < 1e-4f,
                "Increasing bonus 4 -> 6 must heal only +2.0 delta");

        // Dead pet: MaxHealth updates while Health stays 0
        CompoundTag deadSrc = src.copy();
        deadSrc.putFloat("Health", 0.0f);
        CompoundTag deadClient = deadSrc.copy();
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(deadSrc, deadClient, offData);
        require(Math.abs(deadClient.getFloat("MaxHealth") - 26.0f) < 1e-4f
                && deadClient.getFloat("Health") == 0.0f,
                "Dead pet must update MaxHealth while keeping Health at 0");

        // Non-training multiplier modifier preserved: (4 + 2) * 1.5 = 9.0
        CompoundTag multSrc = src.copy();
        ListTag arMods = new ListTag();
        CompoundTag multMod = new CompoundTag();
        multMod.putString("name", "test:armor_mult");
        multMod.putByte("op", (byte) 1);
        multMod.putDouble("amount", 0.5);
        arMods.add(multMod);
        multSrc.getCompound("TBF_AttributeDetails").getCompound("armor").put("modifiers", arMods);
        CompoundTag multClient = multSrc.copy();
        PetAttributeModifierApplier.projectOfflineTrainingToClientNbt(multSrc, multClient, offData);
        require(Math.abs(multClient.getCompound("TBF_Attributes").getDouble("armor") - 9.0) < 1e-6,
                "Projection must preserve existing multiplier modifiers: (4 + 2) * 1.5 = 9.0");

        System.out.println("TraitCombatMathSmokeTest: passed");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
