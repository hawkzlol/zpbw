package com.hawkslol.zpbw.visualpreview;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class VisualSettingsScreen extends Screen {
    private static final int PANEL_HEIGHT = 166;
    private final VisualSettings settings;
    private boolean saved = true;
    private int left, top, panelWidth;

    VisualSettingsScreen(VisualSettings settings) {
        super(Component.literal("ZPBW Visual Preview"));
        this.settings = settings;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(270, width - 16);
        left = (width - panelWidth) / 2;
        top = (height - PANEL_HEIGHT) / 2;
        int x = left + 14, usable = panelWidth - 28;
        Button toggle = addRenderableWidget(Button.builder(toggleLabel(), button -> {
            saved = settings.toggle();
            button.setMessage(toggleLabel());
        }).bounds(x, top + 55, usable, 20).tooltip(Tooltip.create(Component.literal(
                "Hold an Etherwarp Conduit, or sneak with an Etherwarp-merged AOTE or AOTV."))).build());
        addRenderableWidget(Button.builder(colorLabel(), button -> {
            saved = settings.nextColor();
            button.setMessage(colorLabel());
        }).bounds(x, top + 81, usable - 28, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
                .bounds(x, top + 132, usable, 20).build());
        setInitialFocus(toggle);
    }

    private Component toggleLabel() {
        return Component.literal("Destination outline: " + (settings.enabled() ? "On" : "Off"));
    }

    private Component colorLabel() {
        return Component.literal("Color: " + settings.tint().label);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int right = left + panelWidth, bottom = top + PANEL_HEIGHT;
        int accent = settings.tint().argb;
        graphics.fillGradient(left, top, right, bottom, 0xFA1C2A31, 0xFA111A20);
        graphics.outline(left, top, panelWidth, PANEL_HEIGHT, 0xFF52636A);
        graphics.fill(left + 1, top + 1, right - 1, top + 3, accent);
        graphics.text(getFont(), getTitle(), left + 14, top + 15, 0xFFF5F8F8, false);
        graphics.text(getFont(), "Highlight your Etherwarp landing block.", left + 14, top + 32, 0xFFC7D3D6, false);
        graphics.fill(right - 35, top + 81, right - 14, top + 101, 0xFF182024);
        graphics.fill(right - 32, top + 84, right - 17, top + 98, accent);
        graphics.text(getFont(), saved ? "Movement and interactions use vanilla Minecraft." : "Couldn't save. Changes apply this session.",
                left + 14, top + 113, saved ? 0xFFB7C7C9 : 0xFFFFC578, false);
        graphics.nextStratum();
        super.extractRenderState(graphics);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
