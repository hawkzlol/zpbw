package com.hawkslol.zpbw.nativebridge

import net.minecraft.client.Minecraft

/** Minecraft 26.2 already allocates a full-sized native buffer for long clipboard strings. */
internal object NativeReportClipboard {
    fun write(report: String) {
        Minecraft.getInstance().keyboardHandler.clipboard = report
    }
}
