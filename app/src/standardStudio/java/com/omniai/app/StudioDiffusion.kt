package com.omniai.app

import android.content.Context
import android.graphics.Bitmap

internal object StudioDiffusion {
    val included = false
    fun generate(context: Context, theme: ArtTheme, palette: ArtPalette,
        progress: (Int, Int) -> Unit, done: (Result<Bitmap>) -> Unit): AssistantOperation {
        return AssistantOperation().also {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!it.canceled) done(Result.failure(IllegalStateException("Moteur expérimental non inclus.")))
            }
        }
    }
}
