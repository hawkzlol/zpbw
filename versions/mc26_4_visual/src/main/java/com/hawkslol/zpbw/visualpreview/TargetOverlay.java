package com.hawkslol.zpbw.visualpreview;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.shapes.Shapes;

final class TargetOverlay {
    private TargetOverlay() {}

    static void submit(LevelSubmitContext context, VisualSettings settings) {
        if (!settings.enabled()) return;
        var client = Minecraft.getInstance();
        if (client.gui.screen() != null || client.gui.hud.isHidden()) return;
        var pos = EtherwarpTarget.observed(client);
        if (pos == null) return;
        var shape = client.level.getBlockState(pos).getShape(client.level, pos);
        if (shape.isEmpty()) shape = Shapes.block();
        var frame = context.levelState();
        var camera = frame.cameraRenderState.pos;
        var poses = context.poseStack();
        poses.pushPose();
        try {
            poses.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
            float width = context.gameRenderer().gameRenderState().windowRenderState.appropriateLineWidth + 2f;
            // Submit after terrain with a depth test so nearer blocks can occlude the outline.
            context.submitNodeCollector().order(1).submitShapeOutline(poses, shape,
                    RenderTypes.linesTranslucentNoDepthWrite(), settings.tint().argb, width, true);
        } finally {
            poses.popPose();
        }
    }
}
