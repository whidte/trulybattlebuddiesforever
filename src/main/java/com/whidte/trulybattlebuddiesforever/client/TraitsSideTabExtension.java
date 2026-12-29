package com.whidte.trulybattlebuddiesforever.client;

import com.whidte.trulybattlebuddiesforever.TrulyBattleBuddiesForever;
import com.whidte.trulybattlebuddiesforever.combat.CustomTraitEffectEngine;
import com.whidte.trulybattlebuddiesforever.config.TraitConfig;
import com.whidte.trulybattlebuddiesforever.config.TraitConfigManager;
import com.whidte.trulybattlebuddiesforever.data.PetTraitData;
import com.whidte.trulybattlebuddiesforever.network.NetworkHandler;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitDefinition;
import com.whidte.trulybattlebuddiesforever.registry.PetTraitManager;
import com.whidte.trulybattlebuddiesforever.training.PetStatCapService;
import com.whidte.trulybattlebuddiesforever.training.PetTrainingService;
import com.whidte.trulybattlebuddiesforever.training.TraitMath;
import com.whidte.trulybestfriends.api.TrulyBestFriendsApi;
import com.whidte.trulybestfriends.api.client.TrulySideTabContext;
import com.whidte.trulybestfriends.api.client.TrulySideTabExtension;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 3rd side tab on TBF's {@code TrulyScreen}: Pet Traits & Skills.
 * Uses vanilla Minecraft & parent-mod (truly_best_friends) GUI sprites/textures with 32x32 hero skill icons:
 * - Fullscreen mode (150 x 102): vanilla stone category buttons + inset 3x(32x32) slot tray + shared compact focus strip (cost slots on left, stacked buttons on right).
 * - Compact mode (162 x 68): left vertical vanilla category buttons + top 3x(32x32) slot tray + shared compact focus strip (shifted up 1px).
 */
public final class TraitsSideTabExtension implements TrulySideTabExtension {
    public static final ResourceLocation TAB_ID = TrulyBattleBuddiesForever.rl("traits");
    private static final ResourceLocation TAB_ICON = TrulyBattleBuddiesForever.rl("textures/gui/tab_skills.png");
    private static final ResourceLocation LOCK_ICON = TrulyBattleBuddiesForever.rl("textures/gui/lock_badge.png");
    private static final ResourceLocation BTN_NORMAL = TrulyBattleBuddiesForever.rl("textures/gui/btn_vanilla_normal.png");
    private static final ResourceLocation BTN_HOVER = TrulyBattleBuddiesForever.rl("textures/gui/btn_vanilla_hover.png");
    private static final ResourceLocation BTN_DISABLED = TrulyBattleBuddiesForever.rl("textures/gui/btn_vanilla_disabled.png");

    // Reused parent-mod (truly_best_friends) vanilla-style GUI sprites & slot texture
    private static final ResourceLocation TBF_PANEL_BG = ResourceLocation.fromNamespaceAndPath("truly_best_friends", "panel_bg");
    private static final ResourceLocation TBF_INSET_BG = ResourceLocation.fromNamespaceAndPath("truly_best_friends", "inset_bg");
    private static final ResourceLocation TBF_SLOT_TEX = ResourceLocation.fromNamespaceAndPath("truly_best_friends", "textures/gui/slot.png");

    // Vanilla RecipeBookPage page-turn button sprites (12x17)
    private static final WidgetSprites PAGE_FORWARD_SPRITES = new WidgetSprites(
            ResourceLocation.withDefaultNamespace("recipe_book/page_forward"),
            ResourceLocation.withDefaultNamespace("recipe_book/page_forward_highlighted"));
    private static final WidgetSprites PAGE_BACKWARD_SPRITES = new WidgetSprites(
            ResourceLocation.withDefaultNamespace("recipe_book/page_backward"),
            ResourceLocation.withDefaultNamespace("recipe_book/page_backward_highlighted"));

    private static final String[] CATEGORIES = {"defense", "attack", "special"};
    private static final int SLOTS_PER_PAGE = 3;
    private static final int ICON_SIZE = 32;
    private static final int SLOT_SIZE = 32; // tight 32x32 slot for 32x32 icons
    private static final int COST_SLOT_SIZE = 18; // 1px vanilla slot frame + 16x16 item

    private String selectedCategory = "defense";
    private @Nullable String focusedTraitId;
    private int pageIndex;

    // Cached interactive rects from last render
    private int trayX, trayY, trayW, trayH;
    private int prevBtnX, prevBtnY, prevBtnW, prevBtnH;
    private int nextBtnX, nextBtnY, nextBtnW, nextBtnH;
    private int equipBtnX, equipBtnY, equipBtnW, equipBtnH;
    private int upgradeBtnX, upgradeBtnY, upgradeBtnW, upgradeBtnH;
    private final List<CostSlotRect> costSlotRects = new ArrayList<>();
    private @Nullable UpgradePreviewRect upgradePreviewRect;
    private final List<CatTabRect> catTabRects = new ArrayList<>();
    private final List<TraitSlotRect> traitSlotRects = new ArrayList<>();

    private record CatTabRect(String category, int x, int y, int w, int h) {
        boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }
    private record TraitSlotRect(PetTraitDefinition def, int x, int y, int size) {
        boolean hit(double mx, double my) { return mx >= x && mx < x + size && my >= y && my < y + size; }
    }
    private record CostSlotRect(PetTraitDefinition.CostEntry entry, int x, int y, int size, int owned, boolean enough) {
        boolean hit(double mx, double my) { return mx >= x && mx < x + size && my >= y && my < y + size; }
    }
    private record UpgradePreviewRect(int x, int y, int w, int h, int fromTier, int toTier, List<Component> lines) {
        boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    @Override
    public ResourceLocation id() { return TAB_ID; }

    @Override
    public Component tooltip() { return Component.translatable("tab.trulybattlebuddiesforever.traits"); }

    @Override
    public int preferredFullscreenHeight(int availableLeftHeight) {
        return 102; // 3(pad) + 21(tabs) + 3(gap) + 38(tray) + 3(gap) + 31(focus strip) + 3(pad)
    }

    @Override
    public void renderIcon(GuiGraphics g, int x, int y, boolean selected) {
        g.blit(TAB_ICON, x, y, 0, 0, 16, 16, 16, 16);
    }

    @Override
    public void onSelectionChanged(@Nullable UUID petUuid, @Nullable net.minecraft.nbt.CompoundTag petNbt) {
        ensureFocusedTrait();
    }

    private void ensureFocusedTrait() {
        List<PetTraitDefinition> list = PetTraitManager.forCategory(selectedCategory);
        if (list.isEmpty()) {
            focusedTraitId = null;
            return;
        }
        if (focusedTraitId != null) {
            for (PetTraitDefinition d : list) {
                if (d.id().equals(focusedTraitId)) return;
            }
        }
        focusedTraitId = list.get(0).id();
    }

    private static volatile boolean leftPosFieldResolved;
    private static @Nullable Field leftPosField;

    private static int resolveAreaX(TrulySideTabContext ctx) {
        if (ctx.fullscreen()) {
            return ctx.areaX();
        }
        Screen screen = ctx.screen();
        if (screen != null) {
            Integer leftPos = readScreenLeftPos(screen);
            if (leftPos != null) {
                return leftPos + 7;
            }
            int expectedDetailsY = ctx.areaY() + 70; // DETAILS_BUTTON_Y (76) - 6
            int expectedTopPos = ctx.areaY() - 6;    // customTabAreaY = topPos + 6
            for (GuiEventListener child : screen.children()) {
                if (child instanceof AbstractWidget w) {
                    if (w.getWidth() == 10 && w.getHeight() == 10 && w.getY() == expectedDetailsY) {
                        return w.getX() + 1;
                    }
                    if (w.getWidth() == 28 && w.getHeight() == 24 && w.getY() == expectedTopPos) {
                        return w.getX() - 165;
                    }
                }
            }
        }
        return ctx.areaX();
    }

    @Nullable
    private static Integer readScreenLeftPos(Screen screen) {
        Field f = leftPosField;
        if (!leftPosFieldResolved) {
            Class<?> cls = screen.getClass();
            while (cls != null && cls != Object.class) {
                try {
                    Field candidate = cls.getDeclaredField("leftPos");
                    candidate.setAccessible(true);
                    f = candidate;
                    break;
                } catch (NoSuchFieldException ignored) {
                    cls = cls.getSuperclass();
                } catch (Throwable ignored) {
                    break;
                }
            }
            leftPosField = f;
            leftPosFieldResolved = true;
        }
        if (f != null) {
            try {
                return f.getInt(screen);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void drawVanillaPanelBg(GuiGraphics g, int x, int y, int w, int h) {
        g.blitSprite(TBF_PANEL_BG, x, y, w, h);
    }

    private static void drawVanillaInsetBg(GuiGraphics g, int x, int y, int w, int h) {
        g.blitSprite(TBF_INSET_BG, x, y, w, h);
    }

    private static void drawVanillaSlotBg(GuiGraphics g, int x, int y, int w, int h) {
        blitNineSlice(g, TBF_SLOT_TEX, x, y, w, h, 18, 18, 1);
    }

    @Override
    public void renderContent(TrulySideTabContext ctx, GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        catTabRects.clear();
        traitSlotRects.clear();
        costSlotRects.clear();
        upgradePreviewRect = null;
        prevBtnW = prevBtnH = nextBtnW = nextBtnH = 0;
        equipBtnW = equipBtnH = upgradeBtnW = upgradeBtnH = 0;

        int areaX = resolveAreaX(ctx);
        int areaY = ctx.areaY();
        int areaW = ctx.areaW();
        int areaH = ctx.areaH();
        Font font = ctx.font();
        UUID petUuid = ctx.selectedPetUuid();
        if (petUuid == null) {
            Component empty = Component.translatable("tbbf.ui.no_pet");
            g.drawString(font, empty,
                    areaX + (areaW - font.width(empty)) / 2,
                    areaY + (areaH - 8) / 2, 0xFFFFFF, true);
            return;
        }
        if (PetStatCapService.isEntityBlacklisted(null, ctx.selectedPetNbt())) {
            Component blocked = Component.translatable("tbbf.ui.entity_blacklisted");
            g.drawString(font, blocked,
                    areaX + (areaW - font.width(blocked)) / 2,
                    areaY + (areaH - 8) / 2, 0xFF7777, true);
            return;
        }

        ensureFocusedTrait();
        TraitConfig config = TraitConfigManager.get();
        PetTraitData data = ClientTraitCache.getPetData(petUuid, ctx.selectedPetNbt());

        if (ctx.fullscreen()) {
            renderFullscreenLayout(ctx, g, font, config, data, areaX, areaY, areaW, areaH, mouseX, mouseY);
        } else {
            renderCompactLayout(ctx, g, font, config, data, areaX, areaY, areaW, areaH, mouseX, mouseY);
        }
    }

    private void renderFullscreenLayout(TrulySideTabContext ctx, GuiGraphics g, Font font,
                                        TraitConfig config, PetTraitData data,
                                        int areaX, int areaY, int areaW, int areaH,
                                        int mouseX, int mouseY) {
        int pad = 4;
        int innerX = areaX + pad;
        int innerW = areaW - pad * 2; // 142px in 150px pane

        // 1. Top Horizontal Vanilla Stone Category Tabs (y = areaY + 3, h = 21)
        int tabGap = 2;
        int tabW = (innerW - tabGap * (CATEGORIES.length - 1)) / CATEGORIES.length; // 46px
        int tabH = 21;
        int tabY = areaY + 3;
        int tabsTotalW = tabW * CATEGORIES.length + tabGap * (CATEGORIES.length - 1);
        int tabStartX = innerX + (innerW - tabsTotalW) / 2;

        for (int i = 0; i < CATEGORIES.length; i++) {
            String cat = CATEGORIES[i];
            int tx = tabStartX + i * (tabW + tabGap);
            boolean sel = selectedCategory.equals(cat);
            boolean hov = isInRect(mouseX, mouseY, tx, tabY, tabW, tabH);

            if (sel) {
                drawVanillaPanelBg(g, tx, tabY, tabW, tabH);
            } else {
                blitNineSlice(g, hov ? BTN_HOVER : BTN_NORMAL, tx, tabY, tabW, tabH, 16, 16, 2);
            }

            TextureAtlasSprite catSprite = getCategorySprite(cat);
            g.blit(tx + 3, tabY + (tabH - 12) / 2, 0, 12, 12, catSprite);

            String label = Component.translatable("tbbf.category." + cat).getString();
            int availLabelW = tabW - 18;
            float scale = font.width(label) > availLabelW ? Math.max(0.65f, availLabelW / (float) font.width(label)) : 0.85f;
            int scaledW = Math.round(font.width(label) * scale);
            float lx = tx + 16 + Math.max(0, (availLabelW - scaledW) / 2f);
            float ly = tabY + (tabH - 8 * scale) / 2f;
            g.pose().pushPose();
            g.pose().translate(lx, ly, 0);
            g.pose().scale(scale, scale, 1.0f);
            g.drawString(font, label, 0, 0, sel ? 0x3F3F3F : 0xFFFFFF, !sel);
            g.pose().popPose();

            catTabRects.add(new CatTabRect(cat, tx, tabY, tabW, tabH));
        }

        // 2. Hero 32x32 Vanilla Recessed Slot Gallery Tray (y = tabY + 24, h = 38)
        trayX = innerX;
        trayY = tabY + tabH + 3;
        trayW = innerW;
        trayH = 38;
        drawVanillaInsetBg(g, trayX, trayY, trayW, trayH);

        renderHeroSkillSlots(g, font, config, data, trayX, trayY, trayW, trayH, 6, mouseX, mouseY);

        // 3. Shared Compact Focus Strip (bottom segment)
        int focusX = innerX;
        int focusY = trayY + trayH + 3;
        int focusW = innerW;
        int focusH = Math.max(27, areaY + areaH - focusY - 3);
        renderFocusStrip(g, font, config, data, focusX, focusY, focusW, focusH, mouseX, mouseY);
        renderFeedbackToast(g, font, trayX, trayY + 2, trayW);
    }

    private void renderCompactLayout(TrulySideTabContext ctx, GuiGraphics g, Font font,
                                     TraitConfig config, PetTraitData data,
                                     int areaX, int areaY, int areaW, int areaH,
                                     int mouseX, int mouseY) {
        int baseY = areaY - 1;
        // 1. Far-Left Vertical 3-Category Vanilla Stone Rail (20px wide, 3 x 20x20 tabs)
        int tabW = 20;
        int tabH = 20;
        int tabGap = 2;
        int railTotalH = CATEGORIES.length * tabH + (CATEGORIES.length - 1) * tabGap;
        int railX = areaX + 1;
        int railStartY = baseY + Math.max(0, (areaH - railTotalH) / 2);

        for (int i = 0; i < CATEGORIES.length; i++) {
            String cat = CATEGORIES[i];
            int ty = railStartY + i * (tabH + tabGap);
            boolean sel = selectedCategory.equals(cat);
            boolean hov = isInRect(mouseX, mouseY, railX, ty, tabW, tabH);

            if (sel) {
                drawVanillaPanelBg(g, railX, ty, tabW, tabH);
            } else {
                blitNineSlice(g, hov ? BTN_HOVER : BTN_NORMAL, railX, ty, tabW, tabH, 16, 16, 2);
            }

            TextureAtlasSprite catSprite = getCategorySprite(cat);
            g.blit(railX + 3, ty + (tabH - 14) / 2, 0, 14, 14, catSprite);

            catTabRects.add(new CatTabRect(cat, railX, ty, tabW, tabH));
        }

        // 2. Right Main Area (x = areaX + 23, w = areaW - 24 = 138px)
        int rightX = areaX + 23;
        int rightW = areaW - 24;

        // Top Hero 32x32 Vanilla Inset Skill Row (height = 36px)
        trayX = rightX;
        trayY = baseY;
        trayW = rightW;
        trayH = 36;
        drawVanillaInsetBg(g, trayX, trayY, trayW, trayH);

        renderHeroSkillSlots(g, font, config, data, trayX, trayY, trayW, trayH, 5, mouseX, mouseY);

        // Bottom Compact Vanilla Inset Focus Strip (height = 31px when areaH = 68)
        int focusX = rightX;
        int focusY = trayY + trayH + 1;
        int focusW = rightW;
        int focusH = Math.max(27, baseY + areaH - focusY);
        renderFocusStrip(g, font, config, data, focusX, focusY, focusW, focusH, mouseX, mouseY);
        renderFeedbackToast(g, font, trayX, trayY + 2, trayW);
    }

    private void renderHeroSkillSlots(GuiGraphics g, Font font, TraitConfig config, PetTraitData data,
                                      int bx, int by, int bw, int bh, int slotGap,
                                      int mouseX, int mouseY) {
        List<PetTraitDefinition> catTraits = PetTraitManager.forCategory(selectedCategory);
        int totalPages = Math.max(1, (catTraits.size() + SLOTS_PER_PAGE - 1) / SLOTS_PER_PAGE);
        pageIndex = Mth.clamp(pageIndex, 0, totalPages - 1);

        int catWeight = data.getCategoryWeight(selectedCategory, config);
        int reqWeight = config.attribute_training.category_unlock_nodes.requiredWeight(selectedCategory, 1);
        boolean catUnlocked = catWeight >= reqWeight;

        int gap = totalPages > 1 ? Math.min(slotGap, 3) : slotGap;
        int rowW = SLOTS_PER_PAGE * SLOT_SIZE + (SLOTS_PER_PAGE - 1) * gap;
        int startX = bx + (bw - rowW) / 2;
        int startY = by + (bh - SLOT_SIZE) / 2;

        if (totalPages > 1) {
            int arrowW = 12;
            int arrowH = 17;
            int arrowY = by + (bh - arrowH) / 2;
            int sidePad = Math.max(2, (startX - bx - arrowW) / 2);
            if (pageIndex > 0) {
                prevBtnX = bx + sidePad; prevBtnY = arrowY; prevBtnW = arrowW; prevBtnH = arrowH;
                drawRecipeBookPageArrow(g, prevBtnX, prevBtnY, false,
                        isInRect(mouseX, mouseY, prevBtnX, prevBtnY, prevBtnW, prevBtnH));
            }
            if (pageIndex < totalPages - 1) {
                nextBtnX = bx + bw - sidePad - arrowW; nextBtnY = arrowY; nextBtnW = arrowW; nextBtnH = arrowH;
                drawRecipeBookPageArrow(g, nextBtnX, nextBtnY, true,
                        isInRect(mouseX, mouseY, nextBtnX, nextBtnY, nextBtnW, nextBtnH));
            }
        }

        for (int i = 0; i < SLOTS_PER_PAGE; i++) {
            int idx = pageIndex * SLOTS_PER_PAGE + i;
            int sx = startX + i * (SLOT_SIZE + gap);
            int sy = startY;
            // Vanilla 9-sliced slot.png pedestal
            drawVanillaSlotBg(g, sx, sy, SLOT_SIZE, SLOT_SIZE);
            if (idx >= catTraits.size()) {
                continue;
            }

            PetTraitDefinition def = catTraits.get(idx);
            boolean focused = def.id().equals(focusedTraitId);
            boolean equipped = data.isTraitEquipped(def.id());
            boolean hovered = isInRect(mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
            int tier = data.getUnlockedTier(def.id());

            // Selection / equipped translucent tint behind icon
            if (equipped) {
                g.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x26FFD54F);
            } else if (focused) {
                g.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x1EFFFFFF);
            }

            // 32x32 hero skill icon
            renderTraitIcon(g, def, sx, sy, SLOT_SIZE);

            // Crisp 1px selection / equipped frame drawn over the icon edges
            if (equipped) {
                drawOutlineRect(g, sx, sy, SLOT_SIZE, SLOT_SIZE, 0xFFFFD54F);
            } else if (focused) {
                drawOutlineRect(g, sx, sy, SLOT_SIZE, SLOT_SIZE, 0xFFFFFFFF);
            }

            // Vanilla container slot hover highlight
            if (hovered) {
                g.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x38FFFFFF);
            }

            if (!catUnlocked) {
                g.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0x80222222);
                g.blit(LOCK_ICON, sx + SLOT_SIZE - 9, sy + SLOT_SIZE - 10, 0, 0, 7, 8, 7, 8);
            } else {
                if (equipped) {
                    g.fill(sx + 2, sy + 2, sx + 6, sy + 6, 0xBB2B2B2B);
                    g.fill(sx + 3, sy + 3, sx + 5, sy + 5, 0xFFFFD54F);
                }
                if (tier > 0) {
                    String roman = roman(tier);
                    float scale = 0.72f;
                    int tw = Math.round(font.width(roman) * scale);
                    int pillW = tw + 4;
                    int pillH = 8;
                    int px = sx + SLOT_SIZE - 2 - pillW;
                    int py = sy + SLOT_SIZE - 2 - pillH;
                    g.fill(px, py, px + pillW, py + pillH, 0xCC2B2B2B);
                    g.pose().pushPose();
                    g.pose().translate(px + 2, py + 1.2f, 50);
                    g.pose().scale(scale, scale, 1.0f);
                    g.drawString(font, roman, 0, 0, equipped ? 0xFFFFD54F : 0xFFFFFFFF, true);
                    g.pose().popPose();
                }
            }
            traitSlotRects.add(new TraitSlotRect(def, sx, sy, SLOT_SIZE));
        }
    }

    private void renderFocusStrip(GuiGraphics g, Font font, TraitConfig config, PetTraitData data,
                                  int fx, int fy, int fw, int fh, int mouseX, int mouseY) {
        // Vanilla inset container with no detail header; full space for 1:1 cost items + stacked buttons
        drawVanillaInsetBg(g, fx, fy, fw, fh);

        PetTraitDefinition def = PetTraitManager.get(focusedTraitId);
        if (def == null) return;

        int tier = data.getUnlockedTier(def.id());
        boolean equipped = data.isTraitEquipped(def.id());
        boolean isMax = tier >= def.maxTier();
        int catWeight = data.getCategoryWeight(def.category(), config);
        int reqWeight = config.attribute_training.category_unlock_nodes.requiredWeight(def.category(), tier + 1);
        boolean weightOk = catWeight >= reqWeight;

        // Right vertically stacked vanilla buttons (Equip on top, Upgrade on bottom)
        int btnW = 42;
        int btnGap = 1;
        int btnH = Math.max(10, (fh - 4 - btnGap) / 2); // 12px when fh = 29
        int totalBtnH = btnH * 2 + btnGap;
        int btnX = fx + fw - 3 - btnW;
        int topBtnY = fy + (fh - totalBtnH) / 2;
        equipBtnX = btnX; equipBtnY = topBtnY; equipBtnW = btnW; equipBtnH = btnH;
        upgradeBtnX = btnX; upgradeBtnY = topBtnY + btnH + btnGap; upgradeBtnW = btnW; upgradeBtnH = btnH;

        boolean canAffordAll = true;
        Player player = Minecraft.getInstance().player;
        boolean creative = player != null && player.isCreative();

        int costLeft = fx + 3;
        int costRight = btnX - 3;
        int costAreaW = Math.max(COST_SLOT_SIZE, costRight - costLeft);
        int slotY = fy + (fh - COST_SLOT_SIZE) / 2;

        if (isMax) {
            Component maxed = Component.literal("★ ").append(Component.translatable("tbbf.ui.maxed")).append(" ★")
                    .withStyle(ChatFormatting.GOLD);
            List<Component> finalLines = buildUpgradePreviewLines(config, def, -1, tier);
            boolean drewSplit = false;
            if (!finalLines.isEmpty()) {
                float badgeScale = Math.min(0.70f, 38.0f / (float) Math.max(1, font.width(maxed)));
                float badgeW = font.width(maxed) * badgeScale;
                int previewW = costAreaW - Math.round(badgeW) - 3;
                if (previewW >= 22) {
                    renderUpgradePreview(g, font, finalLines, costLeft, fy + 2, previewW, fh - 4, -1, tier);
                    float drawX = costRight - badgeW;
                    float drawY = fy + (fh - 8 * badgeScale) / 2f;
                    g.pose().pushPose();
                    g.pose().translate(drawX, drawY, 0);
                    g.pose().scale(badgeScale, badgeScale, 1.0f);
                    g.drawString(font, maxed, 0, 0, 0xFFFFD54F, true);
                    g.pose().popPose();
                    drewSplit = true;
                }
            }
            if (!drewSplit) {
                float s = Math.min(1.0f, costAreaW / (float) Math.max(1, font.width(maxed)));
                float drawW = font.width(maxed) * s;
                float drawX = costLeft + (costAreaW - drawW) / 2f;
                float drawY = fy + (fh - 8 * s) / 2f;
                g.pose().pushPose();
                g.pose().translate(drawX, drawY, 0);
                g.pose().scale(s, s, 1.0f);
                g.drawString(font, maxed, 0, 0, 0xFFFFD54F, true);
                g.pose().popPose();
            }
        } else {
            var costs = def.costsForTier(tier + 1);
            int count = costs.size();
            List<Component> previewLines = buildUpgradePreviewLines(config, def, tier, tier + 1);
            boolean hasPreview = !previewLines.isEmpty();

            int gap = 3;
            if (hasPreview) {
                gap = count > 2 ? 1 : 2;
            } else if (count > 1) {
                gap = Mth.clamp((costAreaW - COST_SLOT_SIZE) / (count - 1) - COST_SLOT_SIZE, 1, 3);
            }
            int stride = COST_SLOT_SIZE + gap;
            int maxVisible = Math.max(1, (costAreaW + gap) / stride);
            int visibleCount = Math.min(count, maxVisible);
            int totalW = visibleCount > 0 ? (visibleCount - 1) * stride + COST_SLOT_SIZE : 0;

            int previewGap = 3;
            int previewW = costAreaW - totalW - previewGap;
            int startX;
            if (hasPreview && previewW >= 22) {
                startX = costRight - totalW;
                renderUpgradePreview(g, font, previewLines, costLeft, fy + 2, previewW, fh - 4, tier, tier + 1);
            } else {
                startX = costLeft + Math.max(0, (costAreaW - totalW) / 2);
            }

            for (int i = 0; i < count; i++) {
                var entry = costs.get(i);
                int owned = player != null ? countOwned(player, entry) : 0;
                boolean enough = creative || owned >= entry.count();
                if (!enough) canAffordAll = false;
                if (i < visibleCount) {
                    renderCostSlot(g, font, entry, startX + i * stride, slotY, owned, enough);
                }
            }
        }

        boolean canEquip = tier > 0 && weightOk;
        String equipLabel = equipped
                ? Component.translatable("tbbf.ui.unequip").getString()
                : Component.translatable("tbbf.ui.equip").getString();
        drawVanillaButton(g, font, equipBtnX, equipBtnY, equipBtnW, equipBtnH, equipLabel,
                canEquip, isInRect(mouseX, mouseY, equipBtnX, equipBtnY, equipBtnW, equipBtnH));

        boolean canUpgrade = !isMax && weightOk && (creative || canAffordAll);
        String upLabel = isMax
                ? Component.translatable("tbbf.ui.max").getString()
                : (tier == 0 ? Component.translatable("tbbf.ui.unlock").getString()
                             : Component.translatable("tbbf.ui.upgrade").getString());
        drawVanillaButton(g, font, upgradeBtnX, upgradeBtnY, upgradeBtnW, upgradeBtnH, upLabel,
                canUpgrade, isInRect(mouseX, mouseY, upgradeBtnX, upgradeBtnY, upgradeBtnW, upgradeBtnH));
    }

    private void renderUpgradePreview(GuiGraphics g, Font font, List<Component> lines,
                                      int x, int y, int w, int h, int fromTier, int toTier) {
        int maxLineW = 1;
        for (Component line : lines) {
            maxLineW = Math.max(maxLineW, font.width(line));
        }
        int lineStep = 9;
        int totalUnscaledH = lines.size() * lineStep - 1;
        float maxScale = lines.size() == 1 ? 0.85f : 0.78f;
        float scaleW = Math.max(1, w - 1) / (float) maxLineW;
        float scaleH = Math.max(1, h) / (float) Math.max(1, totalUnscaledH);
        float scale = Math.max(0.35f, Math.min(maxScale, Math.min(scaleW, scaleH)));
        float startY = y + (h - totalUnscaledH * scale) / 2f;

        g.pose().pushPose();
        g.pose().translate(x + 1, startY, 0);
        g.pose().scale(scale, scale, 1.0f);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), 0, i * lineStep, 0xFFFFFF, true);
        }
        g.pose().popPose();
        upgradePreviewRect = new UpgradePreviewRect(x, y, w, h, fromTier, toTier, lines);
    }

    private void renderCostSlot(GuiGraphics g, Font font, PetTraitDefinition.CostEntry entry,
                                int sx, int sy, int owned, boolean enough) {
        ItemStack icon = resolveDisplayStack(entry);
        drawVanillaSlotBg(g, sx, sy, COST_SLOT_SIZE, COST_SLOT_SIZE);
        if (!enough) {
            g.fill(sx + 1, sy + 1, sx + COST_SLOT_SIZE - 1, sy + COST_SLOT_SIZE - 1, 0x55CC2222);
            drawOutlineRect(g, sx, sy, COST_SLOT_SIZE, COST_SLOT_SIZE, 0xFFAA2222);
        }
        // Original 1:1 item scale (16x16 inside 18x18 vanilla slot)
        g.renderItem(icon, sx + 1, sy + 1);
        String cntStr = String.valueOf(entry.count());
        g.pose().pushPose();
        g.pose().translate(sx + 17 - font.width(cntStr) * 0.75f, sy + 10, 200);
        g.pose().scale(0.75f, 0.75f, 1.0f);
        g.drawString(font, cntStr, 0, 0, enough ? 0xFFFFFF : 0xFF5555, true);
        g.pose().popPose();
        costSlotRects.add(new CostSlotRect(entry, sx, sy, COST_SLOT_SIZE, owned, enough));
    }

    private static void renderFeedbackToast(GuiGraphics g, Font font, int bx, int by, int bw) {
        String feedbackKey = ClientTraitCache.activeFeedbackKey();
        if (feedbackKey.isEmpty()) return;
        float scale = 0.80f;
        int maxTextW = Math.max(24, Math.round((bw - 12) / scale));
        String msg = ellipsize(font, Component.translatable(feedbackKey).getString(), maxTextW);
        int pillW = Math.min(bw - 4, Math.round(font.width(msg) * scale) + 8);
        int pillH = 11;
        int px = bx + (bw - pillW) / 2;
        int py = by;
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        g.fill(px, py, px + pillW, py + pillH, 0xE02A1212);
        drawOutlineRect(g, px, py, pillW, pillH, 0xFFAA3333);
        g.pose().translate(px + (pillW - font.width(msg) * scale) / 2f, py + (pillH - 8 * scale) / 2f, 1);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(font, msg, 0, 0, 0xFFFF7777, true);
        g.pose().popPose();
    }

    private static void drawOutlineRect(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static TextureAtlasSprite getCategorySprite(String cat) {
        var catEffect = switch (cat) {
            case "attack" -> MobEffects.DAMAGE_BOOST;
            case "special" -> MobEffects.SLOW_FALLING;
            default -> MobEffects.DAMAGE_RESISTANCE;
        };
        return Minecraft.getInstance().getMobEffectTextures().get(catEffect);
    }

    private static void drawRecipeBookPageArrow(GuiGraphics g, int x, int y, boolean forward, boolean hovered) {
        WidgetSprites sprites = forward ? PAGE_FORWARD_SPRITES : PAGE_BACKWARD_SPRITES;
        g.blitSprite(sprites.get(true, hovered), x, y, 12, 17);
    }

    private void drawVanillaButton(GuiGraphics g, Font font, int x, int y, int w, int h,
                                   String text, boolean enabled, boolean hovered) {
        ResourceLocation tex = !enabled ? BTN_DISABLED : (hovered ? BTN_HOVER : BTN_NORMAL);
        blitNineSlice(g, tex, x, y, w, h, 16, 16, 2);
        int maxTextW = Math.max(8, w - 4);
        float scaleW = font.width(text) > maxTextW ? Math.max(0.65f, maxTextW / (float) font.width(text)) : 1.0f;
        float scaleH = h < 12 ? Math.max(0.65f, (h - 4) / 8.0f) : 1.0f;
        float scale = Math.min(scaleW, scaleH);
        int scaledW = Math.round(font.width(text) * scale);
        float tx = x + (w - scaledW) / 2f;
        float ty = y + (h - 8 * scale) / 2f;
        g.pose().pushPose();
        g.pose().translate(tx, ty, 0);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, enabled ? 0xFFFFFF : 0xA0A0A0, true);
        g.pose().popPose();
    }

    private static void blitNineSlice(GuiGraphics g, ResourceLocation tex,
                                      int x, int y, int w, int h,
                                      int texW, int texH, int border) {
        if (w <= 0 || h <= 0) return;
        int b = Math.min(border, Math.min(w / 2, h / 2));
        int midW = w - b * 2;
        int midH = h - b * 2;
        int srcMidW = texW - b * 2;
        int srcMidH = texH - b * 2;

        if (b > 0) {
            g.blit(tex, x, y, b, b, 0, 0, b, b, texW, texH);
            g.blit(tex, x + w - b, y, b, b, texW - b, 0, b, b, texW, texH);
            g.blit(tex, x, y + h - b, b, b, 0, texH - b, b, b, texW, texH);
            g.blit(tex, x + w - b, y + h - b, b, b, texW - b, texH - b, b, b, texW, texH);
        }
        if (midW > 0 && b > 0) {
            g.blit(tex, x + b, y, midW, b, b, 0, srcMidW, b, texW, texH);
            g.blit(tex, x + b, y + h - b, midW, b, b, texH - b, srcMidW, b, texW, texH);
        }
        if (midH > 0 && b > 0) {
            g.blit(tex, x, y + b, b, midH, 0, b, b, srcMidH, texW, texH);
            g.blit(tex, x + w - b, y + b, b, midH, texW - b, b, b, srcMidH, texW, texH);
        }
        if (midW > 0 && midH > 0) {
            g.blit(tex, x + b, y + b, midW, midH, b, b, srcMidW, srcMidH, texW, texH);
        }
    }

    @Override
    public void renderTooltip(TrulySideTabContext ctx, GuiGraphics g, int mouseX, int mouseY) {
        UUID petUuid = ctx.selectedPetUuid();
        if (petUuid == null) return;
        TraitConfig config = TraitConfigManager.get();
        PetTraitData data = ClientTraitCache.getPetData(petUuid, ctx.selectedPetNbt());
        Font font = ctx.font();

        for (CatTabRect tab : catTabRects) {
            if (tab.hit(mouseX, mouseY)) {
                int w = data.getCategoryWeight(tab.category(), config);
                int req = config.attribute_training.category_unlock_nodes.maxWeight(tab.category());
                g.renderTooltip(font, Component.translatable("tbbf.tooltip.weight",
                        Component.translatable("tbbf.category." + tab.category()), w, req), mouseX, mouseY);
                return;
            }
        }
        for (TraitSlotRect slot : traitSlotRects) {
            if (slot.hit(mouseX, mouseY)) {
                g.renderComponentTooltip(font, buildTraitTooltip(config, slot.def(), data), mouseX, mouseY);
                return;
            }
        }
        for (CostSlotRect slot : costSlotRects) {
            if (slot.hit(mouseX, mouseY)) {
                g.renderComponentTooltip(font, List.of(
                        resolveDisplayStack(slot.entry()).getHoverName(),
                        Component.literal(slot.owned() + " / " + slot.entry().count())
                                .withStyle(slot.enough() ? ChatFormatting.GREEN : ChatFormatting.RED)
                ), mouseX, mouseY);
                return;
            }
        }
        if (upgradePreviewRect != null && upgradePreviewRect.hit(mouseX, mouseY)) {
            List<Component> tip = new ArrayList<>(upgradePreviewRect.lines().size() + 1);
            Component header = upgradePreviewRect.fromTier() < 0
                    ? Component.translatable("tbbf.tooltip.maxed_preview", roman(upgradePreviewRect.toTier()))
                    : (upgradePreviewRect.fromTier() == 0
                            ? Component.translatable("tbbf.tooltip.unlock_preview", roman(upgradePreviewRect.toTier()))
                            : Component.translatable("tbbf.tooltip.upgrade_preview",
                                    roman(upgradePreviewRect.fromTier()), roman(upgradePreviewRect.toTier())));
            tip.add(header.copy().withStyle(ChatFormatting.GOLD));
            tip.addAll(upgradePreviewRect.lines());
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
            return;
        }
    }

    @Override
    public boolean mouseClicked(TrulySideTabContext ctx, double mouseX, double mouseY, int button) {
        if (button != 0 || ctx.selectedPetUuid() == null) return false;
        for (CatTabRect tab : catTabRects) {
            if (tab.hit(mouseX, mouseY)) {
                selectedCategory = tab.category();
                pageIndex = 0;
                focusedTraitId = null;
                ensureFocusedTrait();
                return true;
            }
        }
        if (prevBtnW > 0 && isInRect(mouseX, mouseY, prevBtnX, prevBtnY, prevBtnW, prevBtnH)) {
            pageIndex = Math.max(0, pageIndex - 1);
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
            return true;
        }
        if (nextBtnW > 0 && isInRect(mouseX, mouseY, nextBtnX, nextBtnY, nextBtnW, nextBtnH)) {
            int totalPages = Math.max(1, (PetTraitManager.forCategory(selectedCategory).size() + SLOTS_PER_PAGE - 1) / SLOTS_PER_PAGE);
            pageIndex = Math.min(totalPages - 1, pageIndex + 1);
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
            return true;
        }
        for (TraitSlotRect slot : traitSlotRects) {
            if (slot.hit(mouseX, mouseY)) {
                focusedTraitId = slot.def().id();
                return true;
            }
        }
        PetTraitDefinition def = PetTraitManager.get(focusedTraitId);
        if (def != null) {
            PetTraitData data = ClientTraitCache.getPetData(ctx.selectedPetUuid(), ctx.selectedPetNbt());
            if (isInRect(mouseX, mouseY, equipBtnX, equipBtnY, equipBtnW, equipBtnH)) {
                boolean equipped = data.isTraitEquipped(def.id());
                NetworkHandler.sendToServer(new NetworkHandler.C2SEquipTraitPacket(
                        ctx.selectedPetUuid(), def.category(), equipped ? "" : def.id()));
                return true;
            }
            if (isInRect(mouseX, mouseY, upgradeBtnX, upgradeBtnY, upgradeBtnW, upgradeBtnH)) {
                if (data.getUnlockedTier(def.id()) >= def.maxTier()) {
                    return true;
                }
                ResourceLocation rl = ResourceLocation.tryParse(def.id());
                if (rl != null) {
                    NetworkHandler.sendToServer(new NetworkHandler.C2SUnlockOrUpgradeTraitPacket(
                            ctx.selectedPetUuid(), rl));
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(TrulySideTabContext ctx, double mouseX, double mouseY, double delta) {
        if (!isInRect(mouseX, mouseY, trayX, trayY, trayW, trayH)) {
            return false;
        }
        int totalPages = Math.max(1, (PetTraitManager.forCategory(selectedCategory).size() + SLOTS_PER_PAGE - 1) / SLOTS_PER_PAGE);
        if (totalPages <= 1) return false;
        pageIndex = Mth.clamp(pageIndex + (delta > 0 ? -1 : 1), 0, totalPages - 1);
        return true;
    }

    private static void renderTraitIcon(GuiGraphics g, PetTraitDefinition def, int slotX, int slotY, int slotSize) {
        int itemSize = Math.max(16, slotSize - 4);
        int itemPad = (slotSize - itemSize) / 2;
        if (def.icon() != null && def.icon().startsWith("item:")) {
            ResourceLocation id = ResourceLocation.tryParse(def.icon().substring(5));
            Item item = id != null ? BuiltInRegistries.ITEM.getOptional(id).orElse(Items.BOOK) : Items.BOOK;
            renderScaledItem(g, new ItemStack(item), slotX + itemPad, slotY + itemPad, itemSize);
            return;
        }
        ResourceLocation tex = ResourceLocation.tryParse(def.icon());
        if (tex != null) {
            int texPad = (slotSize - ICON_SIZE) / 2;
            g.blit(tex, slotX + texPad, slotY + texPad, 0, 0, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
        } else {
            renderScaledItem(g, new ItemStack(Items.BOOK), slotX + itemPad, slotY + itemPad, itemSize);
        }
    }

    private static void renderScaledItem(GuiGraphics g, ItemStack stack, int x, int y, int size) {
        float scale = size / 16.0f;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1.0f);
        g.renderItem(stack, 0, 0);
        g.pose().popPose();
    }

    private static ItemStack resolveDisplayStack(PetTraitDefinition.CostEntry entry) {
        ResourceLocation id = ResourceLocation.tryParse(entry.targetId());
        if (id == null) return new ItemStack(Items.BARRIER);
        if (!entry.isTag()) {
            Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.BARRIER);
            return new ItemStack(item);
        }
        TagKey<Item> tag = TagKey.create(Registries.ITEM, id);
        List<ItemStack> stacks = new ArrayList<>();
        for (Holder<Item> h : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) {
            stacks.add(new ItemStack(h.value()));
        }
        if (stacks.isEmpty()) return new ItemStack(Items.BARRIER);
        int idx = (int) ((System.currentTimeMillis() / 1000L) % stacks.size());
        return stacks.get(idx);
    }

    private static int countOwned(Player player, PetTraitDefinition.CostEntry entry) {
        var matcher = PetTrainingService.buildCostMatcher(entry);
        return matcher == null ? 0 : TrulyBestFriendsApi.countMatchingItems(player, matcher, entry.count());
    }

    private static List<Component> buildTraitTooltip(TraitConfig config, PetTraitDefinition def, PetTraitData data) {
        int tier = data.getUnlockedTier(def.id());
        List<Component> lines = new ArrayList<>();
        Component baseTitle = resolveTraitName(def);
        Component title = tier > 0
                ? baseTitle.copy().append(" " + roman(tier)).withStyle(ChatFormatting.GOLD)
                : baseTitle.copy().withStyle(ChatFormatting.GOLD);
        lines.add(title);
        if (Screen.hasShiftDown()) {
            lines.addAll(splitComponentLines(resolveTraitDesc(config, def, Math.max(1, tier)), ChatFormatting.GRAY));
        } else {
            lines.add(Component.translatable("tbbf.tooltip.hold_shift_details")
                    .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
        String effectKey = (def.effectType() != null && !def.effectType().isEmpty()) ? def.effectType() : def.id();
        if (tier > 0 && effectKey.endsWith(":thou_shalt_not_die")) {
            int maxC = TraitMath.computeDeathSaveMaxCharges(config, tier);
            long nowDayTime = Minecraft.getInstance().level != null
                    ? Minecraft.getInstance().level.getDayTime() : 0L;
            boolean eq = data.isTraitEquipped(def.id()) || data.getEquippedTier(effectKey) > 0;
            int curC;
            if (eq) {
                TraitMath.DeathSaveChargeUpdate upd = TraitMath.computeDeathSaveChargeUpdate(
                        config, tier, data.deathSaveCharges, data.deathSaveAccumTicks,
                        data.deathSaveLastDayTime, nowDayTime);
                curC = upd.charges();
            } else {
                curC = data.deathSaveCharges < 0 ? maxC : Math.min(data.deathSaveCharges, maxC);
            }
            lines.add(Component.translatable("tbbf.tooltip.death_save_charges", curC, maxC)
                    .withStyle(curC > 0 ? ChatFormatting.AQUA : ChatFormatting.RED));
            if (curC < maxC) {
                if (eq) {
                    long remTicks = TraitMath.computeDeathSaveRemainingTicks(
                            config, tier, data.deathSaveCharges, data.deathSaveAccumTicks,
                            data.deathSaveLastDayTime, nowDayTime, true);
                    lines.add(Component.translatable("tbbf.tooltip.death_save_next", formatDurationTicks(remTicks))
                            .withStyle(ChatFormatting.YELLOW));
                } else {
                    lines.add(Component.translatable("tbbf.tooltip.death_save_paused")
                            .withStyle(ChatFormatting.DARK_GRAY));
                }
            }
        }
        return lines;
    }

    private static List<Component> buildUpgradePreviewLines(TraitConfig config, PetTraitDefinition def,
                                                            int fromTier, int toTier) {
        List<Component> lines = new ArrayList<>();
        String id = (def.effectType() != null && !def.effectType().isEmpty()) ? def.effectType() : def.id();
        String blockUnit = Component.translatable("tbbf.upgrade.unit_blocks").getString();
        boolean matchedBuiltin = true;

        if (id.endsWith(":absorption_shield")) {
            var cfg = config.absorption_shield;
            String fromSec = formatCompactNum(Math.max(1, TraitConfig.pickTier(cfg.pulse_interval_ticks, fromTier)) / 20.0) + "s";
            String toSec = formatCompactNum(Math.max(1, TraitConfig.pickTier(cfg.pulse_interval_ticks, toTier)) / 20.0) + "s";
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.interval", fromSec, toSec);
        } else if (id.endsWith(":armor_to_toughness")) {
            var cfg = config.armor_to_toughness;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.armor_ratio",
                    formatCompactNum(TraitConfig.pickTier(cfg.ratios, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.ratios, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.cooldown",
                    formatCompactNum(TraitConfig.pickTier(cfg.break_cooldown_seconds, fromTier)) + "s",
                    formatCompactNum(TraitConfig.pickTier(cfg.break_cooldown_seconds, toTier)) + "s");
        } else if (id.endsWith(":nine_linked_rings")) {
            var cfg = config.nine_linked_rings;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.ring_threshold",
                    formatCompactNum(TraitConfig.pickTier(cfg.eff_hp_ratios, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.eff_hp_ratios, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.ring_regen",
                    formatCompactNum(TraitConfig.pickTier(cfg.combat_regen_seconds, fromTier)) + "s",
                    formatCompactNum(TraitConfig.pickTier(cfg.combat_regen_seconds, toTier)) + "s");
        } else if (id.endsWith(":auto_defensive_counter")) {
            var cfg = config.auto_defensive_counter;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.counter_mult",
                    formatCompactNum(TraitConfig.pickTier(cfg.charge_base_mult, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.charge_base_mult, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.cooldown",
                    formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, fromTier)) + "s",
                    formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, toTier)) + "s");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.range",
                    formatCompactNum(TraitConfig.pickTier(cfg.range, fromTier)) + blockUnit,
                    formatCompactNum(TraitConfig.pickTier(cfg.range, toTier)) + blockUnit);
        } else if (id.endsWith(":short_burst_detonation")) {
            var cfg = config.short_burst_detonation;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.burst",
                    formatCompactNum(TraitConfig.pickTier(cfg.burst_ratios, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.burst_ratios, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.cooldown",
                    formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, fromTier)) + "s",
                    formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, toTier)) + "s");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.cdr",
                    formatCompactNum(TraitConfig.pickTier(cfg.cdr_per_hit_seconds, fromTier)) + "s",
                    formatCompactNum(TraitConfig.pickTier(cfg.cdr_per_hit_seconds, toTier)) + "s");
        } else if (id.endsWith(":overflow_armor_penetration")) {
            var cfg = config.overflow_armor_penetration;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.armor_pen",
                    formatCompactNum(TraitConfig.pickTier(cfg.pen_ratios, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.pen_ratios, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.overflow",
                    formatCompactNum(TraitConfig.pickTier(cfg.overflow_bonus_mult, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.overflow_bonus_mult, toTier) * 100.0) + "%");
        } else if (id.endsWith(":lifesteal")) {
            var cfg = config.lifesteal;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.lifesteal",
                    formatCompactNum(TraitConfig.pickTier(cfg.ratios, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.ratios, toTier) * 100.0) + "%");
        } else if (id.endsWith(":movement_speed_percent")) {
            var cfg = config.movement_speed_percent;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.speed",
                    formatCompactNum(TraitConfig.pickTier(cfg.tiers, fromTier) * 100.0) + "%",
                    formatCompactNum(TraitConfig.pickTier(cfg.tiers, toTier) * 100.0) + "%");
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.step_height",
                    formatCompactNum(TraitMath.computeStepHeightBonus(config, fromTier)) + blockUnit,
                    formatCompactNum(TraitMath.computeStepHeightBonus(config, toTier)) + blockUnit);
        } else if (id.endsWith(":follow_range_bonus")) {
            var cfg = config.follow_range_bonus;
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.follow_range",
                    formatCompactNum(TraitConfig.pickTier(cfg.flat_blocks, fromTier)) + blockUnit,
                    formatCompactNum(TraitConfig.pickTier(cfg.flat_blocks, toTier)) + blockUnit);
        } else if (id.endsWith(":thou_shalt_not_die")) {
            String chargeUnit = Component.translatable("tbbf.upgrade.unit_charges").getString();
            addUpgradeDiff(lines, fromTier, "tbbf.upgrade.charges",
                    TraitMath.computeDeathSaveMaxCharges(config, fromTier) + chargeUnit,
                    TraitMath.computeDeathSaveMaxCharges(config, toTier) + chargeUnit);
        } else {
            matchedBuiltin = false;
        }

        if (!matchedBuiltin) {
            String toMetric = CustomTraitEffectEngine.buildAutoMetric(def, toTier);
            if (fromTier <= 0) {
                if (!toMetric.isEmpty()) {
                    ChatFormatting valColor = fromTier < 0 ? ChatFormatting.GOLD : ChatFormatting.GREEN;
                    lines.add(Component.literal(toMetric).withStyle(valColor));
                }
            } else {
                String fromMetric = CustomTraitEffectEngine.buildAutoMetric(def, fromTier);
                if (!fromMetric.isEmpty() && !toMetric.isEmpty() && !fromMetric.equals(toMetric)) {
                    lines.add(Component.literal(fromMetric).withStyle(ChatFormatting.WHITE)
                            .append(Component.literal("→").withStyle(ChatFormatting.GRAY))
                            .append(Component.literal(toMetric).withStyle(ChatFormatting.GREEN)));
                }
            }
        }
        return lines;
    }

    private static void addUpgradeDiff(List<Component> out, int fromTier, String labelKey, String fromVal, String toVal) {
        if (fromTier <= 0) {
            ChatFormatting valColor = fromTier < 0 ? ChatFormatting.GOLD : ChatFormatting.GREEN;
            out.add(Component.translatable(labelKey).withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(" "))
                    .append(Component.literal(toVal).withStyle(valColor)));
            return;
        }
        if (fromVal.equals(toVal)) return;
        out.add(upgradeDiffLine(labelKey, fromVal, toVal));
    }

    private static Component upgradeDiffLine(String labelKey, String fromVal, String toVal) {
        return Component.translatable(labelKey).withStyle(ChatFormatting.GRAY)
                .append(Component.literal(" "))
                .append(Component.literal(fromVal).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("→").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(toVal).withStyle(ChatFormatting.GREEN));
    }

    private static Component blueVal(String text) {
        return Component.literal(text).withStyle(s -> s.withColor(0x55AAFF));
    }

    private static List<Component> splitComponentLines(Component root, ChatFormatting defaultColor) {
        List<Component> out = new ArrayList<>();
        MutableComponent[] cur = {Component.empty()};
        boolean[] hasContent = {false};
        root.visit((style, text) -> {
            int start = 0;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == '\n' || ch == '\r') {
                    if (i > start) {
                        cur[0].append(Component.literal(text.substring(start, i)).withStyle(style));
                        hasContent[0] = true;
                    }
                    if (hasContent[0]) {
                        out.add(cur[0]);
                        cur[0] = Component.empty();
                        hasContent[0] = false;
                    }
                    if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    start = i + 1;
                }
            }
            if (start < text.length()) {
                cur[0].append(Component.literal(text.substring(start)).withStyle(style));
                hasContent[0] = true;
            }
            return Optional.empty();
        }, Style.EMPTY.withColor(defaultColor));
        if (hasContent[0]) {
            out.add(cur[0]);
        }
        return out;
    }

    private static Object[] buildTraitDescArgs(TraitConfig config, String id, int tier) {
        if (id.endsWith(":absorption_shield")) {
            var cfg = config.absorption_shield;
            double sec = Math.max(1, TraitConfig.pickTier(cfg.pulse_interval_ticks, tier)) / 20.0;
            return new Object[] {
                    blueVal(formatCompactNum(sec)),
                    formatCompactNum(cfg.flat_amount),
                    formatCompactNum(cfg.max_health_fraction * 100.0) + "%"
            };
        }
        if (id.endsWith(":armor_to_toughness")) {
            var cfg = config.armor_to_toughness;
            return new Object[] {
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.ratios, tier) * 100.0) + "%"),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.break_cooldown_seconds, tier))),
                    formatCompactNum(cfg.out_of_combat_refill_seconds)
            };
        }
        if (id.endsWith(":nine_linked_rings")) {
            var cfg = config.nine_linked_rings;
            return new Object[] {
                    String.valueOf(cfg.max_rings),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.eff_hp_ratios, tier) * 100.0) + "%"),
                    formatCompactNum(cfg.resistance_duration_ticks / 20.0),
                    roman(cfg.max_resistance_level),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.combat_regen_seconds, tier))),
                    formatCompactNum(cfg.out_of_combat_delay_seconds),
                    formatCompactNum(cfg.out_of_combat_regen_seconds)
            };
        }
        if (id.endsWith(":auto_defensive_counter")) {
            var cfg = config.auto_defensive_counter;
            return new Object[] {
                    formatCompactNum(cfg.charge_seconds),
                    formatCompactNum(cfg.armor_ignore_ratio * 100.0) + "%",
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, tier))),
                    formatCompactNum(cfg.no_target_refund_ratio * 100.0) + "%"
            };
        }
        if (id.endsWith(":short_burst_detonation")) {
            var cfg = config.short_burst_detonation;
            return new Object[] {
                    formatCompactNum(cfg.record_seconds),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.cooldown_seconds, tier))),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.burst_ratios, tier) * 100.0) + "%"),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.cdr_per_hit_seconds, tier)))
            };
        }
        if (id.endsWith(":overflow_armor_penetration")) {
            var cfg = config.overflow_armor_penetration;
            return new Object[] {
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.pen_ratios, tier) * 100.0) + "%"),
                    formatCompactNum(cfg.low_armor_threshold),
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.overflow_bonus_mult, tier) * 100.0) + "%")
            };
        }
        if (id.endsWith(":lifesteal")) {
            var cfg = config.lifesteal;
            return new Object[] {
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.ratios, tier) * 100.0) + "%"),
                    formatCompactNum(cfg.trait_proc_efficiency * 100.0) + "%"
            };
        }
        if (id.endsWith(":movement_speed_percent")) {
            var cfg = config.movement_speed_percent;
            return new Object[] {
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.tiers, tier) * 100.0) + "%"),
                    blueVal(formatCompactNum(TraitMath.computeStepHeightBonus(config, tier)))
            };
        }
        if (id.endsWith(":follow_range_bonus")) {
            var cfg = config.follow_range_bonus;
            return new Object[] {
                    blueVal(formatCompactNum(TraitConfig.pickTier(cfg.flat_blocks, tier)))
            };
        }
        if (id.endsWith(":thou_shalt_not_die")) {
            var cfg = config.thou_shalt_not_die;
            double days = Math.max(1L, cfg.charge_cooldown_ticks) / 24000.0;
            return new Object[] {
                    formatCompactNum(cfg.survive_health),
                    formatCompactNum(days),
                    blueVal(String.valueOf(TraitMath.computeDeathSaveMaxCharges(config, tier)))
            };
        }
        return new Object[0];
    }

    private static Component resolveTraitName(PetTraitDefinition def) {
        String key = traitNameKey(def.id());
        if (I18n.exists(key) || def.displayName().isEmpty()) {
            return Component.translatable(key);
        }
        return Component.literal(def.displayName());
    }

    private static Component resolveTraitDesc(TraitConfig config, PetTraitDefinition def, int tier) {
        String key = traitDescKey(def.id());
        String effectKey = (def.effectType() != null && !def.effectType().isEmpty()) ? def.effectType() : def.id();
        if (I18n.exists(key) || def.description().isEmpty()) {
            return Component.translatable(key, buildTraitDescArgs(config, effectKey, tier));
        }
        return Component.literal(def.description());
    }

    private static String traitNameKey(String id) {
        return "trait." + id.replace(':', '.') + ".name";
    }

    private static String traitDescKey(String id) {
        return "trait." + id.replace(':', '.') + ".desc";
    }

    private static String ellipsize(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String dots = "...";
        int target = Math.max(0, maxWidth - font.width(dots));
        return font.plainSubstrByWidth(text, target) + dots;
    }

    private static String formatCompactNum(double v) {
        if (Math.abs(v - Math.rint(v)) < 1.0e-4) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(java.util.Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String formatDurationTicks(long ticks) {
        long totalSec = Math.max(1L, (ticks + 19L) / 20L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        if (mins > 0L) {
            return String.format(java.util.Locale.ROOT, "%d:%02d", mins, secs);
        }
        return totalSec + "s";
    }

    private static String roman(int tier) {
        return switch (tier) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(tier);
        };
    }

    private static boolean isInRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
