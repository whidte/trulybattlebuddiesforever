package com.whidte.trulybattlebuddiesforever.training;

import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * Exact vanilla Minecraft experience point <-> (level, progress) conversion.
 * Avoids negative/glitched progress bars caused by {@code giveExperiencePoints(-cost)}.
 */
public final class ExactXpUtil {
    private ExactXpUtil() {}

    public static int xpForLevel(int level) {
        if (level <= 0) return 0;
        if (level <= 16) {
            return level * level + 6 * level;
        }
        if (level <= 31) {
            return (int) Math.floor(2.5 * level * level - 40.5 * level + 360.0);
        }
        return (int) Math.floor(4.5 * level * level - 162.5 * level + 2220.0);
    }

    public static int xpBarCap(int level) {
        if (level < 0) return 7;
        if (level >= 30) return 112 + (level - 30) * 9;
        if (level >= 15) return 37 + (level - 15) * 5;
        return 7 + level * 2;
    }

    public static int totalXpFromLevelAndProgress(int level, float progress) {
        if (level <= 0 && progress <= 0f) return 0;
        int base = xpForLevel(Math.max(0, level));
        int bar = xpBarCap(Math.max(0, level));
        int partial = Math.max(0, Math.min(bar, Math.round(progress * bar)));
        return Math.max(0, base + partial);
    }

    public record LevelProgress(int level, float progress) {}

    public static LevelProgress levelAndProgressFromTotalXp(int totalXp) {
        int xp = Math.max(0, totalXp);
        int lo = 0;
        int hi = 21863; // vanilla max safely within signed int
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (xpForLevel(mid) <= xp) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        int level = lo;
        int rem = xp - xpForLevel(level);
        int bar = xpBarCap(level);
        float progress = bar > 0 ? Math.max(0f, Math.min(0.99999f, (float) rem / (float) bar)) : 0f;
        return new LevelProgress(level, progress);
    }

    public static int getTotalXp(Player player) {
        if (player == null) return 0;
        return totalXpFromLevelAndProgress(player.experienceLevel, player.experienceProgress);
    }

    public static boolean consumeXp(ServerPlayer player, int cost) {
        if (player == null || cost <= 0) return true;
        int total = getTotalXp(player);
        if (total < cost) return false;
        int remaining = total - cost;
        LevelProgress lp = levelAndProgressFromTotalXp(remaining);
        player.experienceLevel = lp.level();
        player.experienceProgress = lp.progress();
        player.totalExperience = remaining;
        player.connection.send(new ClientboundSetExperiencePacket(
                player.experienceProgress, player.totalExperience, player.experienceLevel));
        return true;
    }
}
