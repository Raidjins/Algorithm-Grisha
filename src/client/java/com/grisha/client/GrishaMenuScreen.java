package com.grisha.client;

import com.grisha.GrishaEntity;
import com.grisha.GrishaMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

import java.util.Locale;

/**
 * Окно Гриши: слева «живое окно» с видом от третьего лица на Гришу прямо в мире,
 * справа инвентарь Гриши (3x9 + хотбар), под ним — здоровье и голод.
 * Инвентарь игрока в окне не показывается. Панель тёмная, полупрозрачная.
 */
public class GrishaMenuScreen extends AbstractContainerScreen<GrishaMenu> {
    private static final Identifier BACKGROUND =
        Identifier.fromNamespaceAndPath("grisha", "textures/gui/grisha_menu.png");
    private static final Identifier HEART_CONTAINER = Identifier.withDefaultNamespace("hud/heart/container");
    private static final Identifier HEART_FULL = Identifier.withDefaultNamespace("hud/heart/full");
    private static final Identifier HEART_HALF = Identifier.withDefaultNamespace("hud/heart/half");
    private static final Identifier FOOD_EMPTY = Identifier.withDefaultNamespace("hud/food_empty");
    private static final Identifier FOOD_FULL = Identifier.withDefaultNamespace("hud/food_full");
    private static final Identifier FOOD_HALF = Identifier.withDefaultNamespace("hud/food_half");

    /** Поля вокруг панели в текстуре (там нарисована мягкая тень). */
    private static final int TEXTURE_PAD = 4;
    private static final int TEXTURE_WIDTH = GrishaMenu.IMAGE_WIDTH + TEXTURE_PAD * 2;
    private static final int TEXTURE_HEIGHT = GrishaMenu.IMAGE_HEIGHT + TEXTURE_PAD * 2;

    /** Затемнение мира вокруг панели; должно совпадать с базовым цветом тени в текстуре. */
    private static final int DIM_COLOR = 0xC0000000;

    /** «Окно» в левой части панели (координаты от левого верхнего угла панели). Сквозь него видно мир. */
    private static final int HOLE_X = 18;
    private static final int HOLE_Y = 18;
    private static final int HOLE_WIDTH = 202;
    private static final int HOLE_HEIGHT = 186;

    private static final int TITLE_COLOR = 0xFFF3F4F6;
    private static final int LABEL_COLOR = 0xFFC2C5CC;

    /** Координаты Гриши в реальном времени: по центру «окна», в полосе над ним. */
    private static final int COORDS_Y = 5;
    private static final int COORDS_COLOR = 0xFFC2C5CC;

    /** Подпись «Здоровье» и ряд сердец под инвентарём Гриши. */
    private static final int HEALTH_LABEL_X = 242;
    private static final int HEALTH_LABEL_Y = 140;
    private static final int HEARTS_X = 281;
    private static final int HEARTS_Y = 156;

    /** Подпись «Голод» и шкала еды под здоровьем. */
    private static final int HUNGER_LABEL_X = 242;
    private static final int HUNGER_LABEL_Y = 174;
    private static final int FOOD_X = 281;
    private static final int FOOD_Y = 190;

    private static final int ICON_SIZE = 9;
    private static final int ICON_SPACING = 8;
    private static final int ICONS_PER_BAR = 10;

    /** Длительность открытия «как у старого телевизора»: две створки расходятся из центра вверх и вниз. */
    private static final long OPEN_ANIMATION_MILLIS = 420L;
    /** Цвет створок: почти чёрный у краёв экрана и чуть светлее у линии раскрытия. */
    private static final int SHUTTER_DARK = 0xFF050507;
    private static final int SHUTTER_EDGE = 0xFF14141A;
    /** Светящаяся линия на границе створок и её мягкое свечение. */
    private static final int TV_LINE = 0xFFF2F2F2;
    private static final int TV_LINE_GLOW = 0x55FFFFFF;

    /** Момент открытия меню — от него считается анимация створок. */
    private final long openedAtMillis = Util.getMillis();

    private GrishaViewCamera viewCamera;

    public GrishaMenuScreen(GrishaMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, GrishaMenu.IMAGE_WIDTH, GrishaMenu.IMAGE_HEIGHT);
        this.titleLabelX = GrishaMenu.TITLE_X;
        this.titleLabelY = GrishaMenu.TITLE_Y;
    }

    @Override
    protected void init() {
        super.init();
        if (this.minecraft == null || this.minecraft.level == null || this.minecraft.player == null) {
            return;
        }
        if (this.viewCamera == null && this.menu.getGrisha() != null) {
            this.viewCamera = new GrishaViewCamera(this.minecraft);
            this.viewCamera.attach();
        }
        this.updateViewCamera();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        this.updateViewCamera();
    }

    /** Двигает камеру-маркер так, чтобы Гриша оставался в центре «окна». */
    private void updateViewCamera() {
        if (this.viewCamera == null) {
            return;
        }
        GrishaEntity grisha = this.menu.getGrisha();
        if (grisha == null) {
            return;
        }
        this.viewCamera.update(grisha,
            this.leftPos + HOLE_X, this.topPos + HOLE_Y, HOLE_WIDTH, HOLE_HEIGHT);
    }

    @Override
    public void removed() {
        super.removed();
        if (this.viewCamera != null) {
            this.viewCamera.detach();
            this.viewCamera = null;
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Не вызываем super: ваниль затемняет и размывает весь мир, а «окно» с Гришей должно остаться ярким.
        int outerX = this.leftPos - TEXTURE_PAD;
        int outerY = this.topPos - TEXTURE_PAD;
        int outerRight = this.leftPos + GrishaMenu.IMAGE_WIDTH + TEXTURE_PAD;
        int outerBottom = this.topPos + GrishaMenu.IMAGE_HEIGHT + TEXTURE_PAD;

        // Затемняем только то, что вокруг панели (тень панели в текстуре продолжает это затемнение).
        graphics.fill(0, 0, this.width, outerY, DIM_COLOR);
        graphics.fill(0, outerBottom, this.width, this.height, DIM_COLOR);
        graphics.fill(0, outerY, outerX, outerBottom, DIM_COLOR);
        graphics.fill(outerRight, outerY, this.width, outerBottom, DIM_COLOR);

        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, outerX, outerY, 0.0F, 0.0F,
            TEXTURE_WIDTH, TEXTURE_HEIGHT, TEXTURE_WIDTH, TEXTURE_HEIGHT);
    }

    /**
     * Открытие меню как на старом телевизоре: из центра экрана вверх и вниз расходятся
     * две тёмные створки со светящейся линией по краю. Пока они расходятся, меню видно
     * только в расширяющейся полосе посередине (обрезка по scissor).
     */
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float open = this.openProgress();
        if (open >= 1.0F) {
            super.extractRenderState(graphics, mouseX, mouseY, partialTick);
            return;
        }

        double centerY = this.height / 2.0;
        double halfHeight = centerY * open;
        int bandTop = (int) Math.floor(centerY - halfHeight);
        int bandBottom = (int) Math.ceil(centerY + halfHeight);

        graphics.enableScissor(0, bandTop, this.width, bandBottom);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.disableScissor();

        // Верхняя и нижняя створки.
        if (bandTop > 0) {
            graphics.fillGradient(0, 0, this.width, bandTop, SHUTTER_DARK, SHUTTER_EDGE);
            int coreTop = Math.max(0, bandTop - 2);
            graphics.fill(0, Math.max(0, coreTop - 3), this.width, coreTop, TV_LINE_GLOW);
            graphics.fill(0, coreTop, this.width, bandTop, TV_LINE);
        }
        if (bandBottom < this.height) {
            graphics.fillGradient(0, bandBottom, this.width, this.height, SHUTTER_EDGE, SHUTTER_DARK);
            int coreBottom = Math.min(this.height, bandBottom + 2);
            graphics.fill(0, bandBottom, this.width, coreBottom, TV_LINE);
            graphics.fill(0, coreBottom, this.width, Math.min(this.height, coreBottom + 3), TV_LINE_GLOW);
        }
    }

    /** 0..1 — насколько раскрыты створки: 0 — сомкнуты в центре, 1 — меню открыто полностью. */
    private float openProgress() {
        long elapsed = Math.max(0L, Util.getMillis() - this.openedAtMillis);
        float t = Math.min(1.0F, elapsed / (float) OPEN_ANIMATION_MILLIS);
        float inv = 1.0F - t;
        return 1.0F - inv * inv * inv;
    }

    /** Пока идёт открытие, подсказки предметов не показываем — они бы рисовались поверх створок. */
    @Override
    protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (this.openProgress() < 1.0F) {
            return;
        }
        super.extractTooltip(graphics, mouseX, mouseY);
    }

    /** Заголовок «Гриша», его координаты, здоровье и голод; подпись инвентаря игрока не рисуем. */
    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(this.font, this.title, GrishaMenu.TITLE_X, GrishaMenu.TITLE_Y, TITLE_COLOR, false);
        this.extractCoordinates(graphics);
        this.extractHealth(graphics);
        this.extractHunger(graphics);
    }

    /** Координаты Гриши в реальном времени над его «окном»: обновляются каждый кадр. */
    private void extractCoordinates(GuiGraphicsExtractor graphics) {
        GrishaEntity grisha = this.menu.getGrisha();
        if (grisha == null) {
            return;
        }
        String coords = String.format(Locale.ROOT, "X: %.1f, Y: %.1f, Z: %.1f",
            grisha.getX(), grisha.getY(), grisha.getZ());
        graphics.centeredText(this.font, coords, HOLE_X + HOLE_WIDTH / 2, COORDS_Y, COORDS_COLOR);
    }

    /** Ряд сердец как в HUD игрока: 10 сердец, полные и половинки, с учётом реального здоровья. */
    private void extractHealth(GuiGraphicsExtractor graphics) {
        GrishaEntity grisha = this.menu.getGrisha();
        if (grisha == null) {
            return;
        }
        Component label = Component.translatable("container.grisha.health");
        graphics.text(this.font, label, HEALTH_LABEL_X, HEALTH_LABEL_Y, LABEL_COLOR, false);

        int hearts = Mth.ceil(grisha.getMaxHealth() / 2.0F);
        int healthHalves = Mth.ceil(grisha.getHealth());
        this.extractBar(graphics, HEARTS_X, HEARTS_Y, Math.min(hearts, ICONS_PER_BAR), healthHalves,
            HEART_CONTAINER, HEART_FULL, HEART_HALF);
    }

    /** Шкала голода как в HUD игрока: 10 значков еды, полные и половинки. */
    private void extractHunger(GuiGraphicsExtractor graphics) {
        GrishaEntity grisha = this.menu.getGrisha();
        if (grisha == null) {
            return;
        }
        Component label = Component.translatable("container.grisha.hunger");
        graphics.text(this.font, label, HUNGER_LABEL_X, HUNGER_LABEL_Y, LABEL_COLOR, false);

        int hungerHalves = Mth.clamp(grisha.getHunger(), 0, GrishaEntity.MAX_HUNGER);
        this.extractBar(graphics, FOOD_X, FOOD_Y, ICONS_PER_BAR, hungerHalves,
            FOOD_EMPTY, FOOD_FULL, FOOD_HALF);
    }

    /**
     * Рисует ряд из одинаковых значков (сердца или еду).
     *
     * @param halves количество половинок (0..icons*2): каждая пара — полный значок
     */
    private void extractBar(GuiGraphicsExtractor graphics, int x, int y, int icons, int halves,
                            Identifier empty, Identifier full, Identifier half) {
        for (int i = 0; i < icons; i++) {
            int iconX = x + i * ICON_SPACING;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, empty, iconX, y, ICON_SIZE, ICON_SIZE);
            if (halves >= i * 2 + 2) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, full, iconX, y, ICON_SIZE, ICON_SIZE);
            } else if (halves == i * 2 + 1) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, half, iconX, y, ICON_SIZE, ICON_SIZE);
            }
        }
    }

    /** Слоты инвентаря игрока скрыты: они нужны только для переноса предметов. */
    @Override
    protected void extractSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY) {
        if (slot.index >= GrishaMenu.GRISHA_SLOTS) {
            return;
        }
        super.extractSlot(graphics, slot, mouseX, mouseY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Повторное нажатие I закрывает меню, как и Esc.
        if (GrishaModClient.isOpenMenuKey(event)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }
}
