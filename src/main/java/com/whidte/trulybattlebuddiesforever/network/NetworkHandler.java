package com.whidte.trulybattlebuddiesforever.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.client.ClientTraitCache;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.PetTrainingService;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 1.20.1 Forge networking using SimpleChannel (all 6 C2S/S2C packets).
 */
public final class NetworkHandler {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            TrulyBattleBuddiesForever.rl("main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    private NetworkHandler() {}

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, C2STrainPetAttributePacket.class,
                C2STrainPetAttributePacket::encode, C2STrainPetAttributePacket::decode,
                C2STrainPetAttributePacket::handle);
        CHANNEL.registerMessage(id++, C2SUnlockOrUpgradeTraitPacket.class,
                C2SUnlockOrUpgradeTraitPacket::encode, C2SUnlockOrUpgradeTraitPacket::decode,
                C2SUnlockOrUpgradeTraitPacket::handle);
        CHANNEL.registerMessage(id++, C2SEquipTraitPacket.class,
                C2SEquipTraitPacket::encode, C2SEquipTraitPacket::decode,
                C2SEquipTraitPacket::handle);
        CHANNEL.registerMessage(id++, S2CSyncTraitRegistryPacket.class,
                S2CSyncTraitRegistryPacket::encode, S2CSyncTraitRegistryPacket::decode,
                S2CSyncTraitRegistryPacket::handle);
        CHANNEL.registerMessage(id++, S2CSyncPetTraitDataPacket.class,
                S2CSyncPetTraitDataPacket::encode, S2CSyncPetTraitDataPacket::decode,
                S2CSyncPetTraitDataPacket::handle);
        CHANNEL.registerMessage(id++, S2CCounterBeamVfxPacket.class,
                S2CCounterBeamVfxPacket::encode, S2CCounterBeamVfxPacket::decode,
                S2CCounterBeamVfxPacket::handle);
    }

    public static void sendToServer(Object packet) {
        CHANNEL.sendToServer(packet);
    }

    public static void sendRegistryToPlayer(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        String configJson = TraitConfigManager.toJson(TraitConfigManager.get());
        JsonArray arr = new JsonArray();
        for (PetTraitDefinition def : PetTraitManager.all()) {
            arr.add(def.toJson());
        }
        Map<String, Double> caps = PetStatCapService.getEffectiveCapsForPlayer(player.getServer(), player.getUUID());
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new S2CSyncTraitRegistryPacket(configJson, arr.toString(), caps));
    }

    public static void sendPetDataToPlayer(ServerPlayer player, UUID petUuid, @Nullable PetTraitData data,
                                           String feedbackKey) {
        if (player == null || petUuid == null) return;
        CompoundTag tag = data != null ? data.save() : new CompoundTag();
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new S2CSyncPetTraitDataPacket(petUuid, tag, feedbackKey == null ? "" : feedbackKey));
    }

    public static void sendCounterBeam(ServerLevel level, Vec3 from, Vec3 to) {
        BlockPos bp = BlockPos.containing(from);
        CHANNEL.send(PacketDistributor.TRACKING_CHUNK.with(() -> level.getChunkAt(bp)),
                new S2CCounterBeamVfxPacket(from.x, from.y, from.z, to.x, to.y, to.z));
    }

    public static void parseAndApplyDefinitions(String json) {
        try {
            JsonArray arr = TraitConfigManager.GSON.fromJson(json, JsonArray.class);
            Map<String, PetTraitDefinition> map = new LinkedHashMap<>();
            if (arr != null) {
                for (JsonElement el : arr) {
                    if (el.isJsonObject()) {
                        JsonObject obj = el.getAsJsonObject();
                        PetTraitDefinition def = PetTraitDefinition.fromJson("", obj);
                        map.put(def.id(), def);
                    }
                }
            }
            PetTraitManager.setDefinitions(map);
        } catch (Exception e) {
            TrulyBattleBuddiesForever.LOGGER.error("Failed to decode synced trait definitions: {}", e.getMessage());
        }
    }

    public record C2STrainPetAttributePacket(UUID petUuid, ResourceLocation attributeId) {
        static void encode(C2STrainPetAttributePacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.petUuid);
            buf.writeResourceLocation(p.attributeId);
        }
        static C2STrainPetAttributePacket decode(FriendlyByteBuf buf) {
            return new C2STrainPetAttributePacket(buf.readUUID(), buf.readResourceLocation());
        }
        static void handle(C2STrainPetAttributePacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer sp = ctx.get().getSender();
                if (sp != null) {
                    PetTrainingService.ActionResult res = PetTrainingService.trainAttribute(sp, p.petUuid, p.attributeId);
                    sendPetDataToPlayer(sp, p.petUuid, res.data(), res.feedbackKey());
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SUnlockOrUpgradeTraitPacket(UUID petUuid, ResourceLocation traitId) {
        static void encode(C2SUnlockOrUpgradeTraitPacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.petUuid);
            buf.writeResourceLocation(p.traitId);
        }
        static C2SUnlockOrUpgradeTraitPacket decode(FriendlyByteBuf buf) {
            return new C2SUnlockOrUpgradeTraitPacket(buf.readUUID(), buf.readResourceLocation());
        }
        static void handle(C2SUnlockOrUpgradeTraitPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer sp = ctx.get().getSender();
                if (sp != null) {
                    PetTrainingService.ActionResult res = PetTrainingService.unlockOrUpgradeTrait(sp, p.petUuid, p.traitId);
                    sendPetDataToPlayer(sp, p.petUuid, res.data(), res.feedbackKey());
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SEquipTraitPacket(UUID petUuid, String category, String traitId) {
        static void encode(C2SEquipTraitPacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.petUuid);
            buf.writeUtf(p.category, 64);
            buf.writeUtf(p.traitId == null ? "" : p.traitId, 256);
        }
        static C2SEquipTraitPacket decode(FriendlyByteBuf buf) {
            return new C2SEquipTraitPacket(buf.readUUID(), buf.readUtf(64), buf.readUtf(256));
        }
        static void handle(C2SEquipTraitPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer sp = ctx.get().getSender();
                if (sp != null) {
                    ResourceLocation rl = (p.traitId == null || p.traitId.isEmpty())
                            ? null : ResourceLocation.tryParse(p.traitId);
                    PetTrainingService.ActionResult res = PetTrainingService.equipTrait(sp, p.petUuid, p.category, rl);
                    sendPetDataToPlayer(sp, p.petUuid, res.data(), res.feedbackKey());
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CSyncTraitRegistryPacket(String configJson, String definitionsJson,
                                             Map<String, Double> playerCaps) {
        static void encode(S2CSyncTraitRegistryPacket p, FriendlyByteBuf buf) {
            buf.writeUtf(p.configJson, 262144);
            buf.writeUtf(p.definitionsJson, 262144);
            buf.writeVarInt(p.playerCaps.size());
            for (var e : p.playerCaps.entrySet()) {
                buf.writeUtf(e.getKey(), 128);
                buf.writeDouble(e.getValue());
            }
        }
        static S2CSyncTraitRegistryPacket decode(FriendlyByteBuf buf) {
            String cfg = buf.readUtf(262144);
            String defs = buf.readUtf(262144);
            int n = buf.readVarInt();
            Map<String, Double> caps = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) {
                caps.put(buf.readUtf(128), buf.readDouble());
            }
            return new S2CSyncTraitRegistryPacket(cfg, defs, caps);
        }
        static void handle(S2CSyncTraitRegistryPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () ->
                    () -> ClientTraitCache.applyRegistry(p.configJson, p.definitionsJson, p.playerCaps)));
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CSyncPetTraitDataPacket(UUID petUuid, CompoundTag dataTag,
                                            String feedbackKey) {
        static void encode(S2CSyncPetTraitDataPacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.petUuid);
            buf.writeNbt(p.dataTag);
            buf.writeUtf(p.feedbackKey == null ? "" : p.feedbackKey, 128);
        }
        static S2CSyncPetTraitDataPacket decode(FriendlyByteBuf buf) {
            return new S2CSyncPetTraitDataPacket(
                    buf.readUUID(),
                    buf.readNbt(),
                    buf.readUtf(128));
        }
        static void handle(S2CSyncPetTraitDataPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () ->
                    () -> ClientTraitCache.applyPetData(p.petUuid, p.dataTag, p.feedbackKey)));
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CCounterBeamVfxPacket(double fromX, double fromY, double fromZ,
                                          double toX, double toY, double toZ) {
        static void encode(S2CCounterBeamVfxPacket p, FriendlyByteBuf buf) {
            buf.writeDouble(p.fromX); buf.writeDouble(p.fromY); buf.writeDouble(p.fromZ);
            buf.writeDouble(p.toX); buf.writeDouble(p.toY); buf.writeDouble(p.toZ);
        }
        static S2CCounterBeamVfxPacket decode(FriendlyByteBuf buf) {
            return new S2CCounterBeamVfxPacket(
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble());
        }
        static void handle(S2CCounterBeamVfxPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () ->
                    () -> ClientTraitCache.spawnCounterBeam(
                            p.fromX, p.fromY, p.fromZ, p.toX, p.toY, p.toZ)));
            ctx.get().setPacketHandled(true);
        }
    }
}
