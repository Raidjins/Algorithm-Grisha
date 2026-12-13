package dev.raidjins.aiminecraft.gui;

import dev.raidjins.aiminecraft.ai.AiApiClient;
import dev.raidjins.aiminecraft.task.NpcAgentManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Locale;

public final class NpcControlScreen extends Screen {
    private EditBox instructionField;
    private String statusOverride;
    private int requestGeneration;
    private float previewYaw = 180.0F;
    private float previewPitch = -8.0F;
    private boolean draggingPreview;
    private double lastDragX;
    private double lastDragY;

    public NpcControlScreen() {
        super(Component.literal("Гриша"));
    }

    @Override
    protected void init() {
        int rightWidth = Math.min(205, Math.max(180, width / 3));
        int rightX = width - rightWidth - 10;

        int stopWidth = 48;
        int sendWidth = 68;
        int gap = 6;
        int fieldWidth = Math.max(80, rightX - 20 - 12 - sendWidth - stopWidth - gap * 2);
        int fieldY = height - 52;
        instructionField = new EditBox(font, 12, fieldY, fieldWidth, 20,
                Component.literal("Поручение NPC"));
        instructionField.setMaxLength(256);
        instructionField.setTextColor(0xFFFFFFFF);
        instructionField.setTextColorUneditable(0xFFE0E0E0);
        instructionField.setHint(Component.literal("Поручение для Гриши"));
        addRenderableWidget(instructionField);
        addRenderableWidget(Button.builder(Component.literal("Отправить"), button -> submitInstruction())
                .bounds(12 + fieldWidth + gap, fieldY, sendWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Стоп"), button -> {
                    NpcAgentManager.stop(Minecraft.getInstance());
                    statusOverride = null;
                })
                .bounds(12 + fieldWidth + gap + sendWidth + gap, fieldY, stopWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Закрыть"), button -> onClose())
                .bounds(rightX + rightWidth - 74, height - 25, 64, 18).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD010141B);
        int rightWidth = Math.min(205, Math.max(180, width / 3));
        int rightX = width - rightWidth - 10;
        int panelBottom = height - 31;
        graphics.fill(rightX, 34, width - 10, panelBottom, 0xA0262D38);
        super.extractRenderState(graphics, mouseX, mouseY, delta);

        graphics.text(font, "Гриша", 12, 12, 0xFFFFFFFF, true);
        NpcAgentManager.ClientView view = NpcAgentManager.getClientView();
        graphics.text(font, "Гриша", rightX + 8, 40, 0xFFFFFFFF, true);
        renderGrisha(graphics, view, rightX + 8, 58, width - 18, 156);
        graphics.text(font, "Зажми ЛКМ на модели и двигай мышь для обзора 360°.",
                rightX + 8, 150, 0xFFDAE2EA, true);

        String health = String.format(Locale.ROOT, "Здоровье: %.1f / %.1f", view.health(), view.maxHealth());
        graphics.text(font, health, rightX + 8, 162, 0xFFE0E0E0, true);
        int barX = rightX + 8;
        int barY = 176;
        int barWidth = rightWidth - 16;
        graphics.fill(barX, barY, barX + barWidth, barY + 6, 0xFF552C32);
        if (view.maxHealth() > 0) {
            int currentWidth = (int) (barWidth * Math.max(0.0F,
                    Math.min(1.0F, view.health() / view.maxHealth())));
            graphics.fill(barX, barY, barX + currentWidth, barY + 6, 0xFFE55353);
        }

        graphics.text(font, "Инвентарь", rightX + 8, 188, 0xFFFFFFFF, true);
        renderInventory(graphics, view.inventory(), rightX + 8, 202);

        int leftWidth = Math.max(90, rightX - 20);
        graphics.text(font, "Состояние", 12, 42, 0xFFFFFFFF, true);
        String status = statusOverride != null ? statusOverride : view.status();
        List<net.minecraft.util.FormattedCharSequence> lines =
                font.split(Component.literal(status), leftWidth);
        for (int i = 0; i < Math.min(lines.size(), 6); i++) {
            graphics.text(font, lines.get(i), 12, 60 + i * 12, 0xFFE0E0E0, true);
        }
        graphics.text(font, "Команды //ai по-прежнему управляют твоим игроком.",
                12, height - 76, 0xFF9BA7B4, true);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int rightWidth = Math.min(205, Math.max(180, width / 3));
        int rightX = width - rightWidth - 10;
        if (event.button() == 0 && event.x() >= rightX + 8 && event.x() <= width - 18
                && event.y() >= 58 && event.y() <= 146) {
            draggingPreview = true;
            lastDragX = event.x();
            lastDragY = event.y();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (draggingPreview) {
            previewYaw = (previewYaw + (float) ((event.x() - lastDragX) * 1.2)) % 360.0F;
            previewPitch = Math.max(-65.0F, Math.min(65.0F,
                    previewPitch + (float) ((event.y() - lastDragY) * 0.8)));
            lastDragX = event.x();
            lastDragY = event.y();
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingPreview = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        requestGeneration++;
        super.onClose();
    }

    private void renderGrisha(
            GuiGraphicsExtractor graphics, NpcAgentManager.ClientView view, int x0, int y0, int x1, int y1) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || view.entityId() < 0) {
            graphics.text(font, "Сначала создай NPC:", x0, y0 + 26, 0xFFB8C2CC, true);
            graphics.text(font, "//ai spawn", x0, y0 + 42, 0xFFFFFFFF, true);
            return;
        }
        Entity entity = client.level.getEntity(view.entityId());
        if (!(entity instanceof LivingEntity living)) {
            graphics.text(font, "Гриша загружается...", x0, y0 + 26, 0xFFB8C2CC, true);
            return;
        }

        EntityRenderer<? super LivingEntity, ?> renderer =
                client.getEntityRenderDispatcher().getRenderer(living);
        var renderState = renderer.createRenderState(living, 1.0F);
        renderState.shadowPieces.clear();
        renderState.outlineColor = 0;
        if (renderState instanceof AvatarRenderState avatarState) {
            avatarState.bodyRot = 0.0F;
            avatarState.yRot = 0.0F;
            avatarState.xRot = previewPitch;
            avatarState.isCrouching = false;
            avatarState.walkAnimationPos = 0.0F;
            avatarState.walkAnimationSpeed = 0.0F;
        }
        Vector3f translation = new Vector3f(0.0F, renderState.boundingBoxHeight / 2.0F, 0.0F);
        Quaternionf rotation = new Quaternionf()
                .rotateZ((float) Math.PI)
                .rotateY((float) Math.toRadians(previewYaw));
        Quaternionf cameraAngle = new Quaternionf().rotateX((float) Math.toRadians(previewPitch * 0.25F));
        graphics.entity(renderState, 58.0F, translation, rotation, cameraAngle, x0, y0, x1, y1);
    }

    private void renderInventory(
            GuiGraphicsExtractor graphics, List<ItemStack> inventory, int left, int top) {
        for (int slot = 0; slot < 36; slot++) {
            int x = left + (slot % 9) * 18;
            int y = top + (slot / 9) * 18;
            graphics.fill(x, y, x + 17, y + 17, 0xFF3B424B);
            graphics.fill(x + 1, y + 1, x + 16, y + 16, 0xFF242A32);
            if (slot < inventory.size()) {
                ItemStack stack = inventory.get(slot);
                graphics.item(stack, x + 1, y + 1);
                graphics.itemDecorations(font, stack, x + 1, y + 1);
            }
        }
    }

    private void submitInstruction() {
        String instruction = instructionField.getValue().trim();
        if (instruction.isEmpty()) {
            statusOverride = "Введи поручение для NPC.";
            return;
        }
        if (NpcAgentManager.getClientView().entityId() < 0) {
            statusOverride = "Сначала создай NPC командой //ai spawn.";
            return;
        }

        int generation = ++requestGeneration;
        statusOverride = "ИИ составляет план поручения...";
        AiApiClient.plan(instruction).whenComplete((plan, error) -> Minecraft.getInstance().execute(() -> {
            if (generation != requestGeneration || Minecraft.getInstance().gui.screen() != this) {
                return;
            }
            if (error != null) {
                statusOverride = "Не удалось получить план. Проверь API и настройки.";
                return;
            }
            if (plan.steps().size() == 1 && plan.steps().get(0).action().equals("unsupported")) {
                statusOverride = "Это поручение пока не поддерживается.";
                return;
            }
            NpcAgentManager.submitPlan(Minecraft.getInstance(), plan.steps());
            instructionField.setValue("");
            statusOverride = null;
        }));
    }
}
