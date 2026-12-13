package dev.raidjins.aiminecraft.gui;

import dev.raidjins.aiminecraft.ai.AiApiClient;
import dev.raidjins.aiminecraft.config.ApiConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;

public final class ApiSettingsScreen extends Screen {
    private final Screen parent;
    private EditBox endpointField;
    private EditBox modelField;
    private EditBox apiKeyField;
    private String status = "Ключ хранится только до закрытия игры.";

    public ApiSettingsScreen(Screen parent) {
        super(Component.literal("Настройки AI API"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int centerX = width / 2;
        int fieldWidth = Math.min(360, width - 40);
        int left = centerX - fieldWidth / 2;

        endpointField = new EditBox(font, left, 62, fieldWidth, 20, Component.literal("Адрес API"));
        endpointField.setMaxLength(512);
        endpointField.setValue(ApiConfig.getBaseUrl());
        addRenderableWidget(endpointField);

        modelField = new EditBox(font, left, 105, fieldWidth, 20, Component.literal("Модель"));
        modelField.setMaxLength(128);
        modelField.setValue(ApiConfig.getModel());
        addRenderableWidget(modelField);

        apiKeyField = new EditBox(font, left, 148, fieldWidth, 20, Component.literal("API-ключ"));
        apiKeyField.setMaxLength(2048);
        apiKeyField.setHint(Component.literal("Вставь API-ключ"));
        apiKeyField.addFormatter((text, cursor) ->
                FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        addRenderableWidget(apiKeyField);

        int buttonWidth = 76;
        int buttonGap = 4;
        int buttonStart = centerX - (buttonWidth * 4 + buttonGap * 3) / 2;
        int buttonY = 190;
        addRenderableWidget(Button.builder(Component.literal("Проверить"), button -> testConnection())
                .bounds(buttonStart, buttonY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("OpenRouter"), button -> useOpenRouter())
                .bounds(buttonStart + buttonWidth + buttonGap, buttonY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Сохранить"), button -> saveSettings())
                .bounds(buttonStart + (buttonWidth + buttonGap) * 2, buttonY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Очистить"), button -> clearKey())
                .bounds(buttonStart + (buttonWidth + buttonGap) * 3, buttonY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Назад"), button -> Minecraft.getInstance().gui.setScreen(parent))
                .bounds(centerX - 50, height - 34, 100, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 28, 0xFFFFFFFF, true);
        int left = width / 2 - Math.min(360, width - 40) / 2;
        graphics.text(font, "Адрес совместимого API (HTTPS)", left, 50, 0xFFA0A0A0, true);
        graphics.text(font, "Модель", left, 93, 0xFFA0A0A0, true);
        graphics.text(font, "API-ключ (не сохраняется на диск)", left, 136, 0xFFA0A0A0, true);
        graphics.text(font, status, width / 2 - font.width(status) / 2, 220, 0xFFE0E0E0, true);
    }

    private void saveSettings() {
        try {
            ApiConfig.save(endpointField.getValue(), modelField.getValue());
            if (!apiKeyField.getValue().isBlank()) {
                ApiConfig.setApiKey(apiKeyField.getValue());
                apiKeyField.setValue("");
            }
            status = "Настройки сохранены. API-ключ останется только в памяти игры.";
        } catch (IOException exception) {
            status = "Не удалось сохранить настройки.";
        }
    }

    private void useOpenRouter() {
        endpointField.setValue("https://openrouter.ai/api/v1");
        modelField.setValue("openrouter/auto");
        status = "OpenRouter выбран. Добавь ключ OpenRouter и нажми «Сохранить».";
    }

    private void clearKey() {
        ApiConfig.setApiKey("");
        apiKeyField.setValue("");
        status = "API-ключ очищен.";
    }

    private void testConnection() {
        String key = apiKeyField.getValue().isBlank() ? ApiConfig.getApiKey() : apiKeyField.getValue();
        status = "Проверка подключения...";
        AiApiClient.testConnection(endpointField.getValue(), modelField.getValue(), key)
                .whenComplete((ignored, error) -> Minecraft.getInstance().execute(() -> {
                    if (Minecraft.getInstance().gui.screen() == this) {
                        status = error == null
                                ? "Подключение успешно."
                                : "Ошибка подключения. Проверь адрес, модель и ключ.";
                    }
                }));
    }
}
