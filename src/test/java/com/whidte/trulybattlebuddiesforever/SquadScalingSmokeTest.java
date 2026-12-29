package com.whidte.trulybattlebuddiesforever;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;

public final class SquadScalingSmokeTest {
    public static void main(String[] args) {
        TraitConfig cfg = new TraitConfig();

        // H_eff soft cap curve
        require(Math.abs(cfg.computeEffectiveHp(40.0) - 40.0) < 1e-6, "H_eff(40)=40");
        require(Math.abs(cfg.computeEffectiveHp(60.0) - 60.0) < 1e-6, "H_eff(60)=60");
        require(Math.abs(cfg.computeEffectiveHp(160.0) - 95.0) < 1e-6, "H_eff(160)=95");
        require(Math.abs(cfg.computeEffectiveHp(260.0) - 110.0) < 1e-6, "H_eff(260)=110");

        cfg.system.hp_soft_cap.enabled = false;
        require(Math.abs(cfg.computeEffectiveHp(260.0) - 260.0) < 1e-6, "H_eff disabled returns raw HP");

        System.out.println("SquadScalingSmokeTest: passed");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
