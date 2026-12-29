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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 1.21.1 NeoForge networking for Truly Battle Buddies Forever (all 6 C2S/S2C packets).
 */
public final class NetworkHandler {
    private static final String PROTOCOL = "1";

    private NetworkHandler() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar(PROTOCOL);
        r.playToServer(C2STrainPetAttributePacket.TYPE, C2STrainPetAttributePacket.STREAM_CODEC,
                C2STrainPetAttributePacket::handle);
        r.playToServer(C2SUnlockOrUpgradeTraitPacket.TYPE, C2SUnlockOrUpgradeTraitPacket.STREAM_CODEC,
                C2SUnlockOrUpgradeTraitPacket::handle);
        r.playToServer(C2SEquipTraitPacket.TYPE, C2SEquipTraitPacket.STREAM_CODEC,
                C2SEquipTraitPacket::handle);

        r.playToClient(S2CSyncTraitRegistryPacket.TYPE, S2CSyncTraitRegistryPacket.STREAM_CODEC,
                (pkt, ctx) -> {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        ctx.enqueueWork(() -> ClientTraitCache.applyRegistry(
                                pkt.configJson(), pkt.definitionsJson(), pkt.playerCaps()));
                    }
                });
        r.playToClient(S2CSyncPetTraitDataPacket.TYPE, S2CSyncPetTraitDataPacket.STREAM_CODEC,
                (pkt, ctx) -> {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        ctx.enqueueWork(() -> ClientTraitCache.applyPetData(
                                pkt.petUuid(), pkt.dataTag(), pkt.feedbackKey()));
                    }
                });
        r.playToClient(S2CCounterBeamVfxPacket.TYPE, S2CCounterBeamVfxPacket.STREAM_CODEC,
                (pkt, ctx) -> {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        ctx.enqueueWork(() -> ClientTraitCache.spawnCounterBeam(
                                pkt.fromX(), pkt.fromY(), pkt.fromZ(),
                                pkt.toX(), pkt.toY(), pkt.toZ()));
                    }
                });
    }

    public static void sendToServer(CustomPacketPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    public static void sendRegistryToPlayer(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        String configJson = TraitConfigManager.toJson(TraitConfigManager.get());
        JsonArray arr = new JsonArray();
        for (PetTraitDefinition def : PetTraitManager.all()) {
            arr.add(def.toJson());
        }
        Map<String, Double> caps = PetStatCapService.getEffectiveCapsForPlayer(player.getServer(), player.getUUID());
        PacketDistributor.sendToPlayer(player,
                new S2CSyncTraitRegistryPacket(configJson, arr.toString(), caps));
    }

    public static void sendPetDataToPlayer(ServerPlayer player, UUID petUuid, @Nullable PetTraitData data,
                                           String feedbackKey) {
        if (player == null || petUuid == null) return;
        CompoundTag tag = data != null ? data.save() : new CompoundTag();
        PacketDistributor.sendToPlayer(player, new S2CSyncPetTraitDataPacket(
                petUuid, tag, feedbackKey == null ? "" : feedbackKey));
    }

    public static void sendCounterBeam(ServerLevel level, Vec3 from, Vec3 to) {
        PacketDistributor.sendToPlayersTrackingChunk(level,
                new net.minecraft.world.level.ChunkPos(net.minecraft.core.BlockPos.containing(from)),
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

    // ---- Packet Records ----

    public record C2STrainPetAttributePacket(UUID petUuid, ResourceLocation attributeId) implements CustomPacketPayload {
        public static final Type<C2STrainPetAttributePacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("train_pet_attribute"));
        public static final StreamCodec<FriendlyByteBuf, C2STrainPetAttributePacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.petUuid);
                    buf.writeResourceLocation(p.attributeId);
                },
                buf -> new C2STrainPetAttributePacket(buf.readUUID(), buf.readResourceLocation()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        static void handle(C2STrainPetAttributePacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sp) {
                    PetTrainingService.ActionResult res = PetTrainingService.trainAttribute(sp, pkt.petUuid, pkt.attributeId);
                    sendPetDataToPlayer(sp, pkt.petUuid, res.data(), res.feedbackKey());
                }
            });
        }
    }

    public record C2SUnlockOrUpgradeTraitPacket(UUID petUuid, ResourceLocation traitId) implements CustomPacketPayload {
        public static final Type<C2SUnlockOrUpgradeTraitPacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("unlock_upgrade_trait"));
        public static final StreamCodec<FriendlyByteBuf, C2SUnlockOrUpgradeTraitPacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.petUuid);
                    buf.writeResourceLocation(p.traitId);
                },
                buf -> new C2SUnlockOrUpgradeTraitPacket(buf.readUUID(), buf.readResourceLocation()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        static void handle(C2SUnlockOrUpgradeTraitPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sp) {
                    PetTrainingService.ActionResult res = PetTrainingService.unlockOrUpgradeTrait(sp, pkt.petUuid, pkt.traitId);
                    sendPetDataToPlayer(sp, pkt.petUuid, res.data(), res.feedbackKey());
                }
            });
        }
    }

    public record C2SEquipTraitPacket(UUID petUuid, String category, String traitId) implements CustomPacketPayload {
        public static final Type<C2SEquipTraitPacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("equip_trait"));
        public static final StreamCodec<FriendlyByteBuf, C2SEquipTraitPacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.petUuid);
                    buf.writeUtf(p.category, 64);
                    buf.writeUtf(p.traitId == null ? "" : p.traitId, 256);
                },
                buf -> new C2SEquipTraitPacket(buf.readUUID(), buf.readUtf(64), buf.readUtf(256)));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        static void handle(C2SEquipTraitPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.player() instanceof ServerPlayer sp) {
                    ResourceLocation rl = (pkt.traitId == null || pkt.traitId.isEmpty())
                            ? null : ResourceLocation.tryParse(pkt.traitId);
                    PetTrainingService.ActionResult res = PetTrainingService.equipTrait(sp, pkt.petUuid, pkt.category, rl);
                    sendPetDataToPlayer(sp, pkt.petUuid, res.data(), res.feedbackKey());
                }
            });
        }
    }

    public record S2CSyncTraitRegistryPacket(String configJson, String definitionsJson,
                                             Map<String, Double> playerCaps) implements CustomPacketPayload {
        public static final Type<S2CSyncTraitRegistryPacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("sync_trait_registry"));
        public static final StreamCodec<FriendlyByteBuf, S2CSyncTraitRegistryPacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUtf(p.configJson, 262144);
                    buf.writeUtf(p.definitionsJson, 262144);
                    buf.writeVarInt(p.playerCaps.size());
                    for (var e : p.playerCaps.entrySet()) {
                        buf.writeUtf(e.getKey(), 128);
                        buf.writeDouble(e.getValue());
                    }
                },
                buf -> {
                    String cfg = buf.readUtf(262144);
                    String defs = buf.readUtf(262144);
                    int n = buf.readVarInt();
                    Map<String, Double> caps = new LinkedHashMap<>();
                    for (int i = 0; i < n; i++) {
                        caps.put(buf.readUtf(128), buf.readDouble());
                    }
                    return new S2CSyncTraitRegistryPacket(cfg, defs, caps);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record S2CSyncPetTraitDataPacket(UUID petUuid, CompoundTag dataTag,
                                            String feedbackKey) implements CustomPacketPayload {
        public static final Type<S2CSyncPetTraitDataPacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("sync_pet_trait_data"));
        public static final StreamCodec<FriendlyByteBuf, S2CSyncPetTraitDataPacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.petUuid);
                    buf.writeNbt(p.dataTag);
                    buf.writeUtf(p.feedbackKey == null ? "" : p.feedbackKey, 128);
                },
                buf -> new S2CSyncPetTraitDataPacket(
                        buf.readUUID(),
                        buf.readNbt(),
                        buf.readUtf(128)));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record S2CCounterBeamVfxPacket(double fromX, double fromY, double fromZ,
                                          double toX, double toY, double toZ) implements CustomPacketPayload {
        public static final Type<S2CCounterBeamVfxPacket> TYPE =
                new Type<>(TrulyBattleBuddiesForever.rl("counter_beam_vfx"));
        public static final StreamCodec<FriendlyByteBuf, S2CCounterBeamVfxPacket> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeDouble(p.fromX); buf.writeDouble(p.fromY); buf.writeDouble(p.fromZ);
                    buf.writeDouble(p.toX); buf.writeDouble(p.toY); buf.writeDouble(p.toZ);
                },
                buf -> new S2CCounterBeamVfxPacket(
                        buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
