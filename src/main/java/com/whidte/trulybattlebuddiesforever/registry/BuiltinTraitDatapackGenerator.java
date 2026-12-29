package com.whidte.trulybattlebuddiesforever.registry;

import net.minecraft.SharedConstants;
import net.minecraft.server.packs.PackType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Generates the built-in 9 pet traits as a standalone world datapack under
 * {@code <world>/datapacks/trulybattlebuddiesforever_traits/} when that datapack
 * does not already exist. Once generated, user edits/deletions are never overwritten.
 */
public final class BuiltinTraitDatapackGenerator {
    public static final String PACK_NAME = "trulybattlebuddiesforever_traits";
    private static final String TEMPLATE_BASE =
            "/builtin_datapack/trulybattlebuddiesforever_traits/data/trulybattlebuddiesforever/pet_traits/";
    private static final int FALLBACK_PACK_FORMAT = 48;
    private static final Logger LOGGER = LoggerFactory.getLogger(BuiltinTraitDatapackGenerator.class);

    public static final List<String> TRAIT_FILES = List.of(
            "absorption_shield.json",
            "armor_to_toughness.json",
            "nine_linked_rings.json",
            "auto_defensive_counter.json",
            "short_burst_detonation.json",
            "overflow_armor_penetration.json",
            "lifesteal.json",
            "movement_speed_percent.json",
            "follow_range_bonus.json",
            "thou_shalt_not_die.json"
    );

    private BuiltinTraitDatapackGenerator() {}

    public static void ensureGeneratedIfWorldDatapacksDir(@Nullable Path datapacksDir) {
        if (datapacksDir == null || datapacksDir.getFileName() == null) return;
        if (!"datapacks".equalsIgnoreCase(datapacksDir.getFileName().toString())) return;

        int packFormat = FALLBACK_PACK_FORMAT;
        try {
            packFormat = SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA);
        } catch (Throwable ignored) {
        }
        ensureGenerated(datapacksDir, packFormat);
    }

    public static boolean ensureGenerated(@Nullable Path datapacksDir, int packFormat) {
        if (datapacksDir == null) return false;
        Path packDir = datapacksDir.resolve(PACK_NAME);
        Path packZip = datapacksDir.resolve(PACK_NAME + ".zip");
        if (Files.exists(packDir) || Files.exists(packZip)) {
            return false;
        }

        Path traitsDir = packDir.resolve("data/trulybattlebuddiesforever/pet_traits");
        try {
            Files.createDirectories(traitsDir);
            String mcmeta = "{\n"
                    + "  \"pack\": {\n"
                    + "    \"pack_format\": " + packFormat + ",\n"
                    + "    \"description\": \"Truly Battle Buddies Forever - Built-in Pet Traits\"\n"
                    + "  }\n"
                    + "}\n";
            Files.writeString(packDir.resolve("pack.mcmeta"), mcmeta, StandardCharsets.UTF_8);

            for (String fileName : TRAIT_FILES) {
                try (InputStream in = BuiltinTraitDatapackGenerator.class.getResourceAsStream(TEMPLATE_BASE + fileName)) {
                    if (in == null) {
                        throw new IOException("Missing built-in trait template: " + TEMPLATE_BASE + fileName);
                    }
                    Files.copy(in, traitsDir.resolve(fileName));
                }
            }
            LOGGER.info("Generated built-in pet traits datapack at {}", packDir);
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to generate built-in pet traits datapack at {}: {}", packDir, e.getMessage());
            return false;
        }
    }
}
