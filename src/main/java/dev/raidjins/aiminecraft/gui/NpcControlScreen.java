package dev.raidjins.aiminecraft.gui;

import dev.raidjins.aiminecraft.ai.AiApiClient;
import dev.raidjins.aiminecraft.task.GrishaEntity;
import dev.raidjins.aiminecraft.task.NpcAgentManager;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;

public final class NpcControlScreen extends Screen {
    private static final int PANEL_MARGIN = 8;
    private static final int INVENTORY_COLUMNS = 9;
    private static final int INVENTORY_ROWS = 4;

    private EditBox instructionField;
    private String statusOverride;
    private int requestGeneration;
    private boolean draggingView;
    private double lastDragX;
    private double lastDragY;
    private float orbitYaw;
    private float orbitPitch;
    private GrishaEntity cameraGrisha;
    private Entity previousCameraEntity;
    private CameraType previousCameraType;
    private float previousGrishaYaw;
    private float previousGrishaPitch;
    private float previousGrishaBodyYaw;
    private float previousGrishaHeadYaw;

    public NpcControlScreen() {
        super(Component.literal("Гриша"));
    }

    @Override
    protected void init() {
        int panelWidth = sidebarWidth();
        int panelX = width - panelWidth;
        int innerWidth = panelWidth - PANEL_MARGIN * 2;
        int fieldY = height - 90;

        instructionField = new EditBox(font, panelX + PANEL_MARGIN, fieldY, innerWidth, 20,
                Component.literal("Поручение для Гриши"));
        instructionField.setMaxLength(256);
        instructionField.setTextColor(0xFFFFFFFF);
        instructionField.setTextColorUneditable(0xFFE0E0E0);
        instructionField.setHint(Component.literal("Например: добудь дерево"));
        addRenderableWidget(instructionField);

        int gap = 4;
        int stopWidth = 52;
        int sendWidth = innerWidth - stopWidth - gap;
        int actionY = fieldY + 25;
        addRenderableWidget(Button.builder(Component.literal("Отправить"), button -> submitInstruction())
                .bounds(panelX + PANEL_MARGIN, actionY, sendWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Стоп"), button -> {
                    NpcAgentManager.stop(Minecraft.getInstance());
                    statusOverride = null;
                })
                .bounds(panelX + PANEL_MARGIN + sendWidth + gap, actionY, stopWidth, 20).build());

        int modeWidth = (innerWidth - gap) / 2;
        int modeY = actionY + 24;
        addRenderableWidget(Button.builder(Component.literal("Стоять"), button -> {
                    NpcAgentManager.setFollowing(Minecraft.getInstance(), false);
                    statusOverride = null;
                })
                .bounds(panelX + PANEL_MARGIN, modeY, modeWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Следовать"), button -> {
                    NpcAgentManager.setFollowing(Minecraft.getInstance(), true);
                    statusOverride = null;
                })
                .bounds(panelX + PANEL_MARGIN + modeWidth + gap, modeY, modeWidth, 20).build());

        configureCameraIfAvailable();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        configureCameraIfAvailable();
        int panelWidth = sidebarWidth();
        int panelX = width - panelWidth;
        int panelBottom = height;
        graphics.fill(panelX, 0, width, panelBottom, 0xD012151B);
        graphics.fill(panelX, 0, panelX + 2, panelBottom, 0xCCBDC8D4);
        super.extractRenderState(graphics, mouseX, mouseY, delta);

        NpcAgentManager.ClientView view = NpcAgentManager.getClientView();
        int left = panelX + PANEL_MARGIN;
        int innerWidth = panelWidth - PANEL_MARGIN * 2;
        graphics.text(font, "Гриша", left, 10, 0xFFFFFFFF, true);

        String health = String.format(Locale.ROOT, "Здоровье: %.0f / %.0f HP", view.health(), view.maxHealth());
        graphics.text(font, health, left, 30, 0xFFF2F4F7, true);
        int barY = 44;
        graphics.fill(left, barY, left + innerWidth, barY + 7, 0xFF542D34);
        if (view.maxHealth() > 0) {
            int currentWidth = (int) (innerWidth * Math.max(0.0F,
                    Math.min(1.0F, view.health() / view.maxHealth())));
            graphics.fill(left, barY, left + currentWidth, barY + 7, 0xFFE55353);
        }

        String status = statusOverride != null ? statusOverride : view.status();
        graphics.text(font, "Что делает:", left, 59, 0xFFFFFFFF, true);
        List<net.minecraft.util.FormattedCharSequence> statusLines =
                font.split(Component.literal(status), innerWidth);
        for (int i = 0; i < Math.min(statusLines.size(), 3); i++) {
            graphics.text(font, statusLines.get(i), left, 71 + i * 11, 0xFFE3E7EC, true);
        }

        graphics.text(font, "Инвентарь", left, 110, 0xFFFFFFFF, true);
        renderInventory(graphics, view.inventory(), left, 124);
        if (cameraGrisha != null) {
            String orbitHint = "ЛКМ + мышь — обзор на 360°";
            int hintX = 12;
            int hintY = height - 32;
            int hintWidth = font.width(orbitHint);
            graphics.fill(hintX, hintY, hintX + hintWidth + 12, hintY + 22, 0xB010141A);
            graphics.text(font, orbitHint, hintX + 6, hintY + 7, 0xFFFFFFFF, true);
        }
        if (cameraGrisha == null) {
            graphics.text(font, "//ai spawn", left, 96, 0xFFFFD86B, true);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && event.x() < width - sidebarWidth()) {
            configureCameraIfAvailable();
            if (cameraGrisha != null) {
                draggingView = true;
                lastDragX = event.x();
                lastDragY = event.y();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (draggingView && cameraGrisha != null) {
            orbitYaw = (orbitYaw + (float) (event.x() - lastDragX)) % 360.0F;
            orbitPitch = Math.max(-65.0F, Math.min(65.0F,
                    orbitPitch + (float) ((event.y() - lastDragY) * 0.7)));
            lastDragX = event.x();
            lastDragY = event.y();
            applyOrbitRotation();
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingView = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        applyOrbitRotation();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
    }

    @Override
    public void removed() {
        restoreCamera();
        requestGeneration++;
        super.removed();
    }

    private int sidebarWidth() {
        return Math.min(260, Math.max(195, width / 3));
    }

    private void configureCameraIfAvailable() {
        if (cameraGrisha != null || Minecraft.getInstance().level == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        NpcAgentManager.ClientView view = NpcAgentManager.getClientView();
        Entity entity = view.entityId() < 0 ? null : client.level.getEntity(view.entityId());
        if (!(entity instanceof GrishaEntity grisha)) {
            return;
        }

        cameraGrisha = grisha;
        previousCameraEntity = client.getCameraEntity();
        previousCameraType = client.options.getCameraType();
        previousGrishaYaw = grisha.getYRot();
        previousGrishaPitch = grisha.getXRot();
        previousGrishaBodyYaw = grisha.yBodyRot;
        previousGrishaHeadYaw = grisha.yHeadRot;
        orbitYaw = previousGrishaYaw;
        orbitPitch = 0.0F;
        GrishaRenderer.beginOrbitPreview(
                grisha, previousGrishaBodyYaw, previousGrishaHeadYaw, previousGrishaPitch);
        client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        client.setCameraEntity(grisha);
        applyOrbitRotation();
    }

    private void applyOrbitRotation() {
        if (cameraGrisha == null) {
            return;
        }
        cameraGrisha.setYRot(orbitYaw);
        cameraGrisha.setYHeadRot(orbitYaw);
        cameraGrisha.setYBodyRot(orbitYaw);
        cameraGrisha.setXRot(orbitPitch);
    }

    private void restoreCamera() {
        if (cameraGrisha == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        GrishaRenderer.endOrbitPreview(cameraGrisha);
        cameraGrisha.setYRot(previousGrishaYaw);
        cameraGrisha.setYHeadRot(previousGrishaHeadYaw);
        cameraGrisha.setYBodyRot(previousGrishaBodyYaw);
        cameraGrisha.setXRot(previousGrishaPitch);
        client.options.setCameraType(previousCameraType);
        client.setCameraEntity(previousCameraEntity != null && previousCameraEntity.isAlive()
                ? previousCameraEntity
                : client.player);
        cameraGrisha = null;
    }

    private void renderInventory(
            GuiGraphicsExtractor graphics, List<ItemStack> inventory, int left, int top) {
        for (int slot = 0; slot < INVENTORY_COLUMNS * INVENTORY_ROWS; slot++) {
            int x = left + (slot % INVENTORY_COLUMNS) * 18;
            int y = top + (slot / INVENTORY_COLUMNS) * 18;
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
            statusOverride = "Введи поручение для Гриши.";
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
