package com.hawkslol.zpbw.nativebridge

import org.lwjgl.sdl.SDLClipboard
import org.lwjgl.system.MemoryUtil

internal object NativeReportClipboard {
    fun write(report: String) {
        // SDL's CharSequence overload encodes on the small thread-local LWJGL stack.
        val utf8 = MemoryUtil.memUTF8(report)
        try {
            check(SDLClipboard.SDL_SetClipboardText(utf8)) { "SDL clipboard write failed" }
        } finally {
            MemoryUtil.memFree(utf8)
        }
    }
}
