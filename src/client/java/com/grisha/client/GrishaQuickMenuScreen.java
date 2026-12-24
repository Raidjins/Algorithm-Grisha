package com.grisha.client;

import com.grisha.GrishaEntity;
import com.grisha.GrishaNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Меню быстрых действий Гриши (клавиша Z). Пока только визуальное:
 * затемнённый фон без размытия, Гриша в центре (модель как в инвентаре игрока,
 * поворачивается за мышью) и кольцо из 10 кружков с иконками вокруг него.
 *
 * При открытии проигрывается появление: фон плавно темнеет, Гриша «вырастает»
 * в центре, а затем кружки по очереди выезжают из его центра на свои места.
 *
 * Кружки по часовой стрелке, начиная ровно сверху: уголь, алмаз, дерево, камень, лазурит,
 * домик, стрелочка, крестик, железо, золото. Кольцо симметрично относительно центра.
 *
 * По клику на кружок с ресурсом из него наружу выезжают три кружка поменьше с количеством:
 * 8, 24 и 64 (пока без действий).
 */
public class GrishaQuickMenuScreen extends Screen {
    /** Прозрачность затемнения фона (0..255). */
    private static final int DIM_ALPHA = 0xA8;
    /** За сколько секунд фон плавно затемняется при открытии. */
    private static final float DIM_FADE_SECONDS = 0.20F;

    /** Размеры в логических пикселях для области 480x270; под реальный экран масштабируются целиком. */
    private static final double DESIGN_WIDTH = 480.0;
    private static final double DESIGN_HEIGHT = 270.0;
    /** Радиус кольца, на котором стоят кружки (с запасом сверху и снизу под выезжающие кнопки количества). */
    private static final double RING_RADIUS = 90.0;
    /** Размер кружка вместе с полем вокруг него (сам круг — примерно 34 из 38). */
    private static final double BUTTON_SIZE = 38.0;
    /** Радиус кружка для определения наведения мыши. */
    private static final double BUTTON_HIT_RADIUS = 18.0;
    /** Размер иконки внутри кружка. */
    private static final double ICON_SIZE = 24.0;
    /** Масштаб модели Гриши: пикселей на блок (рост 1.8 блока ≈ 101 px). */
    private static final double MODEL_SCALE = 56.0;
    /** Область, в которой рисуется модель; по её центру считается поворот за мышью. */
    private static final double MODEL_BOX_WIDTH = 140.0;
    private static final double MODEL_BOX_HEIGHT = 150.0;
    /** Первый кружок ровно сверху, остальные — каждые 36° по часовой стрелке: кольцо выровнено по центру. */
    private static final double START_ANGLE_DEGREES = 0.0;
    private static final double ANGLE_STEP_DEGREES = 36.0;

    /** Кружки количества (8, 24, 64), которые выезжают из нажатого кружка с ресурсом. */
    private static final String[] SUB_LABELS = {"8", "24", "64"};
    /** Размер дополнительного кружка и радиус его наведения. */
    private static final double SUB_BUTTON_SIZE = 20.0;
    private static final double SUB_HIT_RADIUS = 10.0;
    /** Расстояние от центра нажатого кружка до центра среднего дополнительного кружка (наружу от кольца). */
    private static final double SUB_OFFSET = 32.0;
    /** Расстояние между соседними дополнительными кружками вдоль касательной к кольцу. */
    private static final double SUB_SPACING = 24.0;
    /** Сколько секунд выезжает один дополнительный кружок и сколько сворачивается. */
    private static final float SUB_OPEN_SECONDS = 0.24F;
    private static final float SUB_CLOSE_SECONDS = 0.14F;
    /** Задержка между выездом соседних кружков количества. */
    private static final float SUB_STAGGER_SECONDS = 0.035F;
    /** Размер дополнительного кружка в начале выезда (доля от обычного) и лёгкий отскок в конце. */
    private static final float SUB_START_SCALE = 0.3F;
    private static final float SUB_OVERSHOOT = 1.3F;
    /** Цвет цифр на кружках количества. */
    private static final int SUB_TEXT_COLOR = 0xFFF3F4F6;

    /** Появление Гриши: за сколько секунд модель вырастает из точки в центре. */
    private static final float GRISHA_APPEAR_SECONDS = 0.26F;
    /** Задержка перед выездом первого кружка (когда Гриша уже почти появился). */
    private static final float BUTTON_START_DELAY_SECONDS = 0.10F;
    /** Задержка между стартом соседних кружков. */
    private static final float BUTTON_STAGGER_SECONDS = 0.025F;
    /** Сколько секунд кружок едет из центра на своё место. */
    private static final float BUTTON_FLY_SECONDS = 0.36F;
    /** Размер кружка в самом начале выезда (доля от обычного). */
    private static final float BUTTON_START_SCALE = 0.25F;
    /** Величина «перелёта» при выезде кружков (лёгкий отскок в конце). */
    private static final float BUTTON_OVERSHOOT = 1.4F;

    private static final Identifier BUTTON = guiTexture("quick_button");
    private static final Identifier BUTTON_HOVER = guiTexture("quick_button_hover");
    private static final Identifier ICON_HOUSE = guiTexture("quick_icon_house");
    private static final Identifier ICON_ARROW = guiTexture("quick_icon_arrow");
    private static final Identifier ICON_CROSS = guiTexture("quick_icon_cross");

    /** Кружок меню: либо предмет (блок), либо своя иконка. */
    private record RingEntry(ItemStack item, Identifier icon) {
    }

    private static final List<RingEntry> ENTRIES = List.of(
        new RingEntry(new ItemStack(Items.COAL_BLOCK), null),      // У — уголь
        new RingEntry(new ItemStack(Items.DIAMOND_BLOCK), null),   // А — алмаз
        new RingEntry(new ItemStack(Items.OAK_LOG), null),         // Д — дерево
        new RingEntry(new ItemStack(Items.STONE), null),           // К — камень
        new RingEntry(new ItemStack(Items.LAPIS_BLOCK), null),     // Л — лазурит
        new RingEntry(null, ICON_HOUSE),                           // домик
        new RingEntry(null, ICON_ARROW),                           // стрелочка
        new RingEntry(null, ICON_CROSS),                           // крестик
        new RingEntry(new ItemStack(Items.IRON_BLOCK), null),      // Ж — железо
        new RingEntry(new ItemStack(Items.GOLD_BLOCK), null)       // З — золото
    );

    /** Сколько всего длится появление: от открытия до последнего приехавшего кружка. */
    private static final float TOTAL_INTRO_SECONDS =
        BUTTON_START_DELAY_SECONDS + (ENTRIES.size() - 1) * BUTTON_STAGGER_SECONDS + BUTTON_FLY_SECONDS;

    private final GrishaEntity grisha;
    private final long openedAtMillis = Util.getMillis();
    /** Индекс кружка с ресурсом, из которого сейчас выехали кнопки количества (-1 — не раскрыт). */
    private int openResourceIndex = -1;
    private long openResourceMillis;
    /** Предыдущий раскрытый кружок, чьи кнопки количества сейчас плавно сворачиваются обратно. */
    private int closingResourceIndex = -1;
    private long closingResourceMillis;

    public GrishaQuickMenuScreen(GrishaEntity grisha) {
        super(Component.translatable("container.grisha.quick_menu"));
        this.grisha = grisha;
    }

    private static Identifier guiTexture(String name) {
        return Identifier.fromNamespaceAndPath("grisha", "textures/gui/" + name + ".png");
    }

    @Override
    public void tick() {
        if (this.minecraft == null || this.minecraft.level == null || this.grisha == null
            || !this.grisha.isAlive() || this.grisha.isRemoved()
            || this.grisha.level() != this.minecraft.level) {
            this.onClose();
            return;
        }
        // Закончившуюся анимацию сворачивания кнопок количества убираем.
        if (this.closingResourceIndex >= 0 && Util.getMillis() - this.closingResourceMillis
            >= Math.round(SUB_CLOSE_SECONDS * 1000.0F)) {
            this.closingResourceIndex = -1;
        }
    }

    /** Меню не ставит игру на паузу: мир продолжает жить, пока оно открыто. */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /**
     * Клик по кружку: стрелочка — Гриша идёт за игроком, крестик — останавливается
     * (меню после этого закрывается); кружок с ресурсом — раскрывает из него три кнопки
     * количества 8 / 24 / 64 (повторный клик сворачивает, клик по другому ресурсу переключает).
     * Клики принимаются только после окончания анимации появления.
     */
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && this.grisha != null
            && this.elapsedSeconds() >= TOTAL_INTRO_SECONDS) {
            double scale = Math.min(this.width / DESIGN_WIDTH, this.height / DESIGN_HEIGHT);
            if (scale > 0.0) {
                double centerX = this.width / 2.0;
                double centerY = this.height / 2.0;
                int clicked = this.findHovered(event.x(), event.y(), centerX, centerY, scale);
                int action = this.actionFor(clicked);
                if (action >= 0
                    && ClientPlayNetworking.canSend(GrishaNetworking.QuickActionPayload.TYPE)) {
                    ClientPlayNetworking.send(new GrishaNetworking.QuickActionPayload(
                        this.grisha.getId(), action));
                    this.onClose();
                    return true;
                }
                if (clicked >= 0 && ENTRIES.get(clicked).item() != null) {
                    this.toggleResourceBranch(clicked);
                    return true;
                }
                if (this.findHoveredSubReady(event.x(), event.y(), centerX, centerY, scale) >= 0) {
                    // Кнопки количества пока без действий — просто не даём клику провалиться дальше.
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    /** Раскрывает кнопки количества для ресурса, сворачивает их при повторном клике или переносит на другой ресурс. */
    private void toggleResourceBranch(int resourceIndex) {
        long now = Util.getMillis();
        if (this.openResourceIndex == resourceIndex) {
            this.closingResourceIndex = resourceIndex;
            this.closingResourceMillis = now;
            this.openResourceIndex = -1;
            return;
        }
        if (this.openResourceIndex >= 0) {
            this.closingResourceIndex = this.openResourceIndex;
            this.closingResourceMillis = now;
        } else if (this.closingResourceIndex == resourceIndex) {
            this.closingResourceIndex = -1;
        }
        this.openResourceIndex = resourceIndex;
        this.openResourceMillis = now;
    }

    /** Действие для кружка: стрелочка — «идти за игроком», крестик — «остановиться», иначе -1. */
    private int actionFor(int index) {
        if (index < 0 || index >= ENTRIES.size()) {
            return -1;
        }
        Identifier icon = ENTRIES.get(index).icon();
        if (icon == ICON_ARROW) {
            return GrishaNetworking.QuickActionPayload.ACTION_FOLLOW;
        }
        if (icon == ICON_CROSS) {
            return GrishaNetworking.QuickActionPayload.ACTION_STOP;
        }
        return -1;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Повторное нажатие Z закрывает меню, как и Esc.
        if (GrishaModClient.isQuickMenuKey(event)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    /** Вместо ванильного фона с размытием — просто затемнение всего мира (плавно проявляется). */
    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float fade = easeOutCubic(this.elapsedSeconds() / DIM_FADE_SECONDS);
        int alpha = Math.round(DIM_ALPHA * fade);
        graphics.fill(0, 0, this.width, this.height, alpha << 24);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        double scale = Math.min(this.width / DESIGN_WIDTH, this.height / DESIGN_HEIGHT);
        if (scale <= 0.0) {
            return;
        }
        long now = Util.getMillis();
        float elapsed = Math.max(0L, now - this.openedAtMillis) / 1000.0F;
        double centerX = this.width / 2.0;
        double centerY = this.height / 2.0;

        // 1. Гриша в центре: «вырастает» из точки, затем стоит как в инвентаре игрока и смотрит за мышью.
        float grishaGrow = easeOutBack(elapsed / GRISHA_APPEAR_SECONDS, 1.2F);
        int boxHalfWidth = (int) Math.ceil(MODEL_BOX_WIDTH * scale / 2.0);
        int boxHalfHeight = (int) Math.ceil(MODEL_BOX_HEIGHT * scale / 2.0);
        int modelScale = (int) Math.round(MODEL_SCALE * scale * grishaGrow);
        int centerXi = (int) Math.round(centerX);
        int centerYi = (int) Math.round(centerY);
        if (modelScale > 0) {
            InventoryScreen.extractEntityInInventoryFollowsMouse(graphics,
                centerXi - boxHalfWidth, centerYi - boxHalfHeight,
                centerXi + boxHalfWidth, centerYi + boxHalfHeight,
                modelScale, 0.0F, (float) mouseX, (float) mouseY, this.grisha);
        }

        // 2. Кружки с иконками: по очереди выезжают из центра Гриши на свои места.
        //    Наведение работает только когда все уже приехали.
        int hovered = elapsed >= TOTAL_INTRO_SECONDS
            ? this.findHovered(mouseX, mouseY, centerX, centerY, scale) : -1;
        int buttonSize = Math.max(1, (int) Math.round(BUTTON_SIZE * scale));
        int iconSize = Math.max(1, (int) Math.round(ICON_SIZE * scale));
        float itemScale = (float) (ICON_SIZE * scale / 16.0);

        for (int i = 0; i < ENTRIES.size(); i++) {
            float progress = (elapsed - BUTTON_START_DELAY_SECONDS - i * BUTTON_STAGGER_SECONDS) / BUTTON_FLY_SECONDS;
            if (progress <= 0.0F) {
                continue;
            }
            // 0..1 — насколько кружок выехал; в конце слегка больше 1 (отскок).
            float travel = easeOutBack(progress, BUTTON_OVERSHOOT);
            float buttonScale = BUTTON_START_SCALE + (1.0F - BUTTON_START_SCALE) * travel;

            double angle = Math.toRadians(START_ANGLE_DEGREES + i * ANGLE_STEP_DEGREES);
            double distance = RING_RADIUS * scale * travel;
            double x = centerX + Math.sin(angle) * distance;
            double y = centerY - Math.cos(angle) * distance;

            graphics.pose().pushMatrix();
            graphics.pose().translate((float) x, (float) y);
            graphics.pose().scale(buttonScale, buttonScale);

            Identifier texture = (i == hovered || i == this.openResourceIndex) ? BUTTON_HOVER : BUTTON;
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
                -buttonSize / 2, -buttonSize / 2,
                0.0F, 0.0F, buttonSize, buttonSize, 64, 64, 64, 64);

            RingEntry entry = ENTRIES.get(i);
            if (entry.item() != null) {
                // Иконка предмета (блока) — как в инвентаре, увеличенная под размер кружка.
                graphics.pose().pushMatrix();
                graphics.pose().scale(itemScale, itemScale);
                graphics.fakeItem(entry.item(), -8, -8);
                graphics.pose().popMatrix();
            } else if (entry.icon() != null) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, entry.icon(),
                    -iconSize / 2, -iconSize / 2,
                    0.0F, 0.0F, iconSize, iconSize, 64, 64, 64, 64);
            }
            graphics.pose().popMatrix();
        }

        // 3. Кнопки количества у выбранного ресурса: старые сворачиваются обратно в кружок,
        //    новые по очереди выезжают из него наружу.
        if (this.closingResourceIndex >= 0) {
            this.extractSubBranch(graphics, this.closingResourceIndex,
                now - this.closingResourceMillis, false, -1, centerX, centerY, scale);
        }
        if (this.openResourceIndex >= 0) {
            int hoveredSub = this.findHoveredSubReady(mouseX, mouseY, centerX, centerY, scale);
            this.extractSubBranch(graphics, this.openResourceIndex,
                now - this.openResourceMillis, true, hoveredSub, centerX, centerY, scale);
        }
    }

    /** Сколько секунд выезжают все три кнопки количества (с учётом задержек между ними). */
    private static float subBranchOpenSeconds() {
        return SUB_OPEN_SECONDS + (SUB_LABELS.length - 1) * SUB_STAGGER_SECONDS;
    }

    /** Номер кнопки количества под мышью, если ветка ресурса уже полностью раскрыта; иначе -1. */
    private int findHoveredSubReady(double mouseX, double mouseY, double centerX, double centerY, double scale) {
        if (this.openResourceIndex < 0) {
            return -1;
        }
        long elapsedMillis = Util.getMillis() - this.openResourceMillis;
        if (elapsedMillis < Math.round(subBranchOpenSeconds() * 1000.0F)) {
            return -1;
        }
        double hitRadius = SUB_HIT_RADIUS * scale;
        double hitRadiusSqr = hitRadius * hitRadius;
        for (int k = 0; k < SUB_LABELS.length; k++) {
            double[] pos = subButtonCenter(this.openResourceIndex, k, centerX, centerY, scale);
            double dx = mouseX - pos[0];
            double dy = mouseY - pos[1];
            if (dx * dx + dy * dy <= hitRadiusSqr) {
                return k;
            }
        }
        return -1;
    }

    /** Центр кнопки количества sub (0..2) для кружка-ресурса resourceIndex на экране. */
    private static double[] subButtonCenter(int resourceIndex, int sub, double centerX, double centerY, double scale) {
        double angle = Math.toRadians(START_ANGLE_DEGREES + resourceIndex * ANGLE_STEP_DEGREES);
        double sin = Math.sin(angle);
        double cos = Math.cos(angle);
        double buttonX = centerX + sin * RING_RADIUS * scale;
        double buttonY = centerY - cos * RING_RADIUS * scale;
        double outward = SUB_OFFSET * scale;
        double along = (sub - 1) * SUB_SPACING * scale;
        // Наружу от центра кольца — по направлению (sin, -cos), вдоль касательной — (cos, sin).
        return new double[]{
            buttonX + sin * outward + cos * along,
            buttonY - cos * outward + sin * along
        };
    }

    /**
     * Рисует три кнопки количества у кружка-ресурса. При открытии они по очереди выезжают
     * из центра кружка наружу и увеличиваются; при закрытии так же плавно втягиваются обратно.
     */
    private void extractSubBranch(GuiGraphicsExtractor graphics, int resourceIndex, long elapsedMillis,
                                  boolean opening, int hoveredSub, double centerX, double centerY, double scale) {
        if (resourceIndex < 0 || resourceIndex >= ENTRIES.size()) {
            return;
        }
        double angle = Math.toRadians(START_ANGLE_DEGREES + resourceIndex * ANGLE_STEP_DEGREES);
        double sin = Math.sin(angle);
        double cos = Math.cos(angle);
        double buttonX = centerX + sin * RING_RADIUS * scale;
        double buttonY = centerY - cos * RING_RADIUS * scale;
        double offsetX = sin * SUB_OFFSET * scale;
        double offsetY = -cos * SUB_OFFSET * scale;
        double tangentX = cos * SUB_SPACING * scale;
        double tangentY = sin * SUB_SPACING * scale;
        int subSize = Math.max(1, (int) Math.round(SUB_BUTTON_SIZE * scale));
        float elapsedSeconds = elapsedMillis / 1000.0F;

        for (int k = 0; k < SUB_LABELS.length; k++) {
            float travel;
            if (opening) {
                float seconds = elapsedSeconds - k * SUB_STAGGER_SECONDS;
                if (seconds <= 0.0F) {
                    continue;
                }
                travel = easeOutBack(seconds / SUB_OPEN_SECONDS, SUB_OVERSHOOT);
            } else {
                float t = clamp01(elapsedSeconds / SUB_CLOSE_SECONDS);
                if (t >= 1.0F) {
                    continue;
                }
                travel = 1.0F - easeOutCubic(t);
            }
            float buttonScale = SUB_START_SCALE + (1.0F - SUB_START_SCALE) * travel;
            double along = k - 1;
            double x = buttonX + (offsetX + tangentX * along) * travel;
            double y = buttonY + (offsetY + tangentY * along) * travel;

            graphics.pose().pushMatrix();
            graphics.pose().translate((float) x, (float) y);
            graphics.pose().scale(buttonScale, buttonScale);

            Identifier texture = opening && k == hoveredSub ? BUTTON_HOVER : BUTTON;
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
                -subSize / 2, -subSize / 2,
                0.0F, 0.0F, subSize, subSize, 64, 64, 64, 64);
            graphics.centeredText(this.font, SUB_LABELS[k], 0, -4, SUB_TEXT_COLOR);
            graphics.pose().popMatrix();
        }
    }

    /** Сколько секунд прошло с открытия меню (не меньше нуля). */
    private float elapsedSeconds() {
        return Math.max(0L, Util.getMillis() - this.openedAtMillis) / 1000.0F;
    }

    /** Номер кружка под мышью или -1, если мышь ни на одном кружке. */
    private int findHovered(double mouseX, double mouseY, double centerX, double centerY, double scale) {
        double hitRadius = BUTTON_HIT_RADIUS * scale;
        double hitRadiusSqr = hitRadius * hitRadius;
        for (int i = 0; i < ENTRIES.size(); i++) {
            double angle = Math.toRadians(START_ANGLE_DEGREES + i * ANGLE_STEP_DEGREES);
            double x = centerX + Math.sin(angle) * RING_RADIUS * scale;
            double y = centerY - Math.cos(angle) * RING_RADIUS * scale;
            double dx = mouseX - x;
            double dy = mouseY - y;
            if (dx * dx + dy * dy <= hitRadiusSqr) {
                return i;
            }
        }
        return -1;
    }

    private static float clamp01(float value) {
        return value < 0.0F ? 0.0F : (value > 1.0F ? 1.0F : value);
    }

    /** Плавное торможение: быстро стартует, мягко останавливается в 1. */
    private static float easeOutCubic(float t) {
        float inv = 1.0F - clamp01(t);
        return 1.0F - inv * inv * inv;
    }

    /** Как easeOutCubic, но в конце чуть перелетает 1 и возвращается — эффект лёгкого отскока. */
    private static float easeOutBack(float t, float overshoot) {
        float x = clamp01(t) - 1.0F;
        float c3 = overshoot + 1.0F;
        return 1.0F + c3 * x * x * x + overshoot * x * x;
    }
}
