package com.whidte.trulybattlebuddiesforever.client;

import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.network.NetworkHandler;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import com.whidte.trulybestfriends.api.client.TrulyBestFriendsClientApi;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ClientTraitCache {
    private static volatile Map<String, Double> playerCaps = Map.of();
    private static final Map<UUID, PetTraitData> PET_DATA = new ConcurrentHashMap<>();
    private static volatile String lastFeedbackKey = "";
    private static volatile long lastFeedbackUntilMs;

    private ClientTraitCache() {}

    public static void registerClientExtensions() {
        TrulyBestFriendsClientApi.registerNonVisualUpdateKey(PetTraitData.ROOT_TAG);
        TrulyBestFriendsClientApi.registerAttributeRowOverlay(new TrainingAttributeRowOverlay());
        TrulyBestFriendsClientApi.registerSideTab(new TraitsSideTabExtension());
        ClientFeedbackOverlay.register();
    }

    public static void applyRegistry(String configJson, String definitionsJson, Map<String, Double> caps) {
        try {
            TraitConfig loaded = TraitConfigManager.fromJson(configJson);
            TraitConfigManager.applySynced(loaded);
        } catch (Exception ignored) {
        }
        NetworkHandler.parseAndApplyDefinitions(definitionsJson);
        playerCaps = new LinkedHashMap<>(caps);
    }

    public static void applyPetData(UUID petUuid, CompoundTag dataTag, String feedbackKey) {
        if (petUuid != null) {
            PET_DATA.put(petUuid, PetTraitData.load(dataTag));
        }
        if (feedbackKey != null && !feedbackKey.isEmpty()) {
            lastFeedbackKey = feedbackKey;
            lastFeedbackUntilMs = System.currentTimeMillis() + 3000L;
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == null) {
                mc.gui.setOverlayMessage(Component.translatable(feedbackKey).withStyle(ChatFormatting.RED), false);
            }
        }
    }

    public static double getPlayerCap(String attrId, TraitConfig.TrainableAttributeConfig attrCfg) {
        double baseCap = "absolute_ceiling".equalsIgnoreCase(attrCfg.cap_source)
                ? attrCfg.absolute_ceiling
                : playerCaps.getOrDefault(attrId, attrCfg.min_cap_floor);
        return TraitMath.clampCapToRuntimeMax(baseCap, PetStatCapService.getRuntimeAttributeMaxValue(attrId));
    }

    public static PetTraitData getPetData(UUID petUuid, @Nullable CompoundTag petNbt) {
        PetTraitData cached = petUuid != null ? PET_DATA.get(petUuid) : null;
        PetTraitData nbtData = (petNbt != null && petNbt.contains(PetTraitData.ROOT_TAG))
                ? PetTraitData.load(petNbt.getCompound(PetTraitData.ROOT_TAG))
                : null;
        if (cached == null) {
            return nbtData != null ? nbtData : new PetTraitData();
        }
        if (nbtData == null) {
            return cached;
        }
        if (cached.mutationSeq > nbtData.mutationSeq) {
            return cached;
        }
        PET_DATA.remove(petUuid, cached);
        return nbtData;
    }

    public static void clear() {
        PET_DATA.clear();
        playerCaps = Map.of();
        lastFeedbackKey = "";
        lastFeedbackUntilMs = 0L;
    }

    public static String activeFeedbackKey() {
        return System.currentTimeMillis() < lastFeedbackUntilMs ? lastFeedbackKey : "";
    }

    public static long activeFeedbackRemainingMs() {
        return Math.max(0L, lastFeedbackUntilMs - System.currentTimeMillis());
    }

    public static void spawnCounterBeam(double fx, double fy, double fz, double tx, double ty, double tz) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        int steps = 16;
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            mc.level.addParticle(
                    i % 2 == 0 ? ParticleTypes.CRIT : ParticleTypes.ENCHANTED_HIT,
                    fx + (tx - fx) * t, fy + (ty - fy) * t, fz + (tz - fz) * t,
                    0.0, 0.02, 0.0);
        }
        mc.level.playLocalSound(tx, ty, tz, SoundEvents.SHIELD_BLOCK, SoundSource.NEUTRAL, 0.9f, 1.35f, false);
    }
}
