package com.whidte.trulybattlebuddiesforever.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player monotonic high-water mark of highest owned pet raw base attributes.
 * Never decreases when pets die or are deleted.
 */
public final class PlayerStatCapSavedData extends SavedData {
    private static final String NAME = "trulybattlebuddiesforever_player_caps";
    private final Map<UUID, Map<String, Double>> highWaterMarks = new HashMap<>();

    public static PlayerStatCapSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(PlayerStatCapSavedData::new, PlayerStatCapSavedData::load),
                NAME);
    }

    public static PlayerStatCapSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        PlayerStatCapSavedData data = new PlayerStatCapSavedData();
        CompoundTag players = tag.getCompound("Players");
        for (String uuidStr : players.getAllKeys()) {
            try {
                UUID owner = UUID.fromString(uuidStr);
                CompoundTag stats = players.getCompound(uuidStr);
                Map<String, Double> map = new LinkedHashMap<>();
                for (String attr : stats.getAllKeys()) {
                    map.put(attr, stats.getDouble(attr));
                }
                data.highWaterMarks.put(owner, map);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag players = new CompoundTag();
        for (var entry : highWaterMarks.entrySet()) {
            CompoundTag stats = new CompoundTag();
            for (var stat : entry.getValue().entrySet()) {
                stats.putDouble(stat.getKey(), stat.getValue());
            }
            players.put(entry.getKey().toString(), stats);
        }
        tag.put("Players", players);
        return tag;
    }

    public double getHighWater(UUID ownerUuid, String attrId) {
        if (ownerUuid == null || attrId == null) return 0.0;
        Map<String, Double> map = highWaterMarks.get(ownerUuid);
        return map == null ? 0.0 : map.getOrDefault(attrId, 0.0);
    }

    public boolean recordBaseStat(UUID ownerUuid, String attrId, double rawBase) {
        if (ownerUuid == null || attrId == null || !Double.isFinite(rawBase) || rawBase <= 0.0) return false;
        Map<String, Double> map = highWaterMarks.computeIfAbsent(ownerUuid, k -> new LinkedHashMap<>());
        double prev = map.getOrDefault(attrId, 0.0);
        if (rawBase > prev + 1.0e-6) {
            map.put(attrId, rawBase);
            setDirty();
            return true;
        }
        return false;
    }
}
