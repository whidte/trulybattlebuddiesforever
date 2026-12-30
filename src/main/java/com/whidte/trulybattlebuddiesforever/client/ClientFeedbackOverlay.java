package com.whidte.trulybattlebuddiesforever.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * Renders action-bar style feedback text on top of any open GUI screen so failure
 * notices from both attribute training and the traits tab remain clearly visible.
 */
public final class ClientFeedbackOverlay {
    private static boolean registered;

    private ClientFeedbackOverlay() {}

    public static void register() {
        if (registered) return;
        registered = true;
        MinecraftForge.EVENT_BUS.addListener(ClientFeedbackOverlay::onScreenRenderPost);
        MinecraftForge.EVENT_BUS.addListener(ClientFeedbackOverlay::onClientLoggingOut);
    }

    private static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientTraitCache.clear();
    }

    private static void onScreenRenderPost(ScreenEvent.Render.Post event) {
        String key = ClientTraitCache.activeFeedbackKey();
        long remMs = ClientTraitCache.activeFeedbackRemainingMs();
        if (key.isEmpty() || remMs <= 0L) return;

        int alpha = remMs >= 1000L ? 255 : (int) Math.max(0L, Math.min(255L, (remMs * 255L) / 1000L));
        if (alpha <= 8) return;

        Minecraft mc = Minecraft.getInstance();
        Screen screen = event.getScreen();
        Font font = mc.font;
        Component msg = Component.translatable(key);
        int textW = font.width(msg);
        int x = (screen.width - textW) / 2;
        int y = Math.max(12, screen.height - 68);
        int color = (alpha << 24) | 0xFF5555;

        GuiGraphics g = event.getGuiGraphics();
        g.pose().pushPose();
        g.pose().translate(0.0F, 0.0F, 450.0F);
        RenderSystem.enableBlend();
        int bg = mc.options.getBackgroundColor(0);
        if (bg != 0) {
            int bgAlpha = (int) Math.round(((bg >>> 24) & 0xFF) * (alpha / 255.0));
            g.fill(x - 2, y - 2, x + textW + 2, y + 11, (bgAlpha << 24) | (bg & 0x00FFFFFF));
        }
        g.drawString(font, msg, x, y, color, true);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }
}
