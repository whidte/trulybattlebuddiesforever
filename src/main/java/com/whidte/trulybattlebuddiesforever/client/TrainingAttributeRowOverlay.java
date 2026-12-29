package com.whidte.trulybattlebuddiesforever.client;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.network.NetworkHandler;
import com.whidte.trulybattlebuddiesforever.training.ExactXpUtil;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import com.whidte.trulybestfriends.api.client.PetAttributeRowContext;
import com.whidte.trulybestfriends.api.client.PetAttributeRowOverlay;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders the compact inline '+' training button on hovered trainable attribute rows
 * inside TBF's {@code PetDetailsSidebar} (both compact and fullscreen modes).
 * Only visible when the row is hovered, not capped, and the player has enough XP (or is Creative).
 */
public final class TrainingAttributeRowOverlay implements PetAttributeRowOverlay {
    private static final ResourceLocation PLUS_ICON = TrulyBattleBuddiesForever.rl("textures/gui/plus_tiny.png");
    private static final int BTN_SIZE = 9;

    @Override
    public boolean forceShowZeroAttribute(ResourceLocation attributeId) {
        TraitConfig.TrainableAttributeConfig cfg = findConfig(attributeId);
        return cfg != null && !PetStatCapService.requiresExistingAttribute(cfg);
    }

    @Override
    public int reservedRightWidth(PetAttributeRowContext ctx) {
        return shouldShowButton(ctx) != null ? BTN_SIZE + 3 : 0;
    }

    @Override
    public void renderOverlay(PetAttributeRowContext ctx, GuiGraphics g, int mouseX, int mouseY) {
        BtnState state = shouldShowButton(ctx);
        if (state == null) return;
        int bx = buttonX(ctx);
        int by = buttonY(ctx);
        boolean hovered = isInside(mouseX, mouseY, bx, by);
        if (hovered) {
            g.fill(bx - 1, by - 1, bx + BTN_SIZE + 1, by + BTN_SIZE + 1, 0x80FFFFFF);
        }
        g.blit(PLUS_ICON, bx, by, 0, 0, BTN_SIZE, BTN_SIZE, BTN_SIZE, BTN_SIZE);
    }

    @Override
    public boolean mouseClicked(PetAttributeRowContext ctx, double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        BtnState state = shouldShowButton(ctx);
        if (state == null) return false;
        int bx = buttonX(ctx);
        int by = buttonY(ctx);
        if (isInside(mouseX, mouseY, bx, by)) {
            NetworkHandler.sendToServer(new NetworkHandler.C2STrainPetAttributePacket(
                    ctx.petUuid(), ctx.attributeId()));
            return true;
        }
        return false;
    }

    @Override
    @Nullable
    public List<Component> getTooltip(PetAttributeRowContext ctx, int mouseX, int mouseY) {
        BtnState state = shouldShowButton(ctx);
        if (state == null) return null;
        if (!isInside(mouseX, mouseY, buttonX(ctx), buttonY(ctx))) return null;

        List<Component> lines = new ArrayList<>();
        if (Screen.hasShiftDown()) {
            lines.add(Component.literal(fmt(state.current) + " / " + fmt(state.cap)).withStyle(ChatFormatting.WHITE));
        }
        lines.add(Component.translatable("tbbf.tooltip.next_gain", "+" + fmt(state.stepRes.actualGain()))
                .withStyle(ChatFormatting.GREEN));
        if (!state.creative) {
            lines.add(Component.translatable("tbbf.tooltip.xp_cost", state.stepRes.xpCost())
                    .withStyle(ChatFormatting.YELLOW));
        }
        if (state.cfg.category_weights != null && !state.cfg.category_weights.isEmpty()) {
            var weightLine = Component.empty();
            boolean first = true;
            var unlockNodes = state.config.attribute_training.category_unlock_nodes;
            for (var e : state.cfg.category_weights.entrySet()) {
                int gain = e.getValue() == null ? 0 : e.getValue();
                if (gain <= 0) continue;
                int curW = state.data.getCategoryWeight(e.getKey(), state.config);
                int maxW = unlockNodes.maxWeight(e.getKey());
                if (curW >= maxW) continue;
                int effectiveGain = Math.min(gain, maxW - curW);
                if (!first) weightLine.append(" / ");
                weightLine.append(Component.translatable("tbbf.tooltip.weight_gain",
                        Component.translatable("tbbf.category." + e.getKey()), effectiveGain));
                first = false;
            }
            if (!first) {
                lines.add(weightLine.withStyle(ChatFormatting.GOLD));
            }
        }
        return lines;
    }

    private record BtnState(TraitConfig config, PetTraitData data, TraitConfig.TrainableAttributeConfig cfg,
                            double current, double cap, TraitMath.TrainingStepResult stepRes, boolean creative) {}

    @Nullable
    private static BtnState shouldShowButton(PetAttributeRowContext ctx) {
        if (!ctx.rowHovered()) return null;
        TraitConfig config = TraitConfigManager.get();
        if (!config.attribute_training.enabled) return null;
        if (PetStatCapService.isEntityBlacklisted(ctx.previewEntity(), ctx.petNbt())) return null;
        TraitConfig.TrainableAttributeConfig cfg = findConfig(ctx.attributeId());
        if (cfg == null) return null;
        if (PetStatCapService.requiresExistingAttribute(cfg)
                && !PetStatCapService.hasAttribute(ctx.previewEntity(), ctx.petNbt(), cfg.attribute)) {
            return null;
        }
        Player player = Minecraft.getInstance().player;
        if (player == null) return null;

        PetTraitData data = ClientTraitCache.getPetData(ctx.petUuid(), ctx.petNbt());
        double rawBase = PetStatCapService.readRawBase(ctx.previewEntity(), ctx.petNbt(), cfg.attribute);
        double bonus = data.getTrainedBonus(cfg.attribute);
        int steps = data.getTrainedSteps(cfg.attribute);
        double cap = ClientTraitCache.getPlayerCap(cfg.attribute, cfg);

        TraitMath.TrainingStepResult stepRes = TraitMath.computeTrainingStep(
                config, cfg, rawBase, bonus, steps, cap);
        if (!stepRes.allowed()) return null;

        boolean creative = player.isCreative();
        if (!creative && ExactXpUtil.getTotalXp(player) < stepRes.xpCost()) return null;
        return new BtnState(config, data, cfg, rawBase + bonus, cap, stepRes, creative);
    }

    @Nullable
    private static TraitConfig.TrainableAttributeConfig findConfig(@Nullable ResourceLocation id) {
        if (id == null) return null;
        String s = id.toString();
        for (TraitConfig.TrainableAttributeConfig cfg : TraitConfigManager.get().attribute_training.trainable_attributes) {
            if (s.equals(cfg.attribute)) return cfg;
        }
        return null;
    }

    private static int buttonX(PetAttributeRowContext ctx) {
        return ctx.rowX() + ctx.rowW() - BTN_SIZE - 2;
    }

    private static int buttonY(PetAttributeRowContext ctx) {
        return ctx.rowY() + Math.max(0, (ctx.rowH() - BTN_SIZE) / 2);
    }

    private static boolean isInside(double mx, double my, int bx, int by) {
        return mx >= bx - 1 && mx < bx + BTN_SIZE + 1 && my >= by - 1 && my < by + BTN_SIZE + 1;
    }

    private static String fmt(double val) {
        double r = Math.round(val * 1000.0) / 1000.0;
        if (Math.abs(r) < 1e-9) return "0";
        return BigDecimal.valueOf(r).stripTrailingZeros().toPlainString();
    }
}
