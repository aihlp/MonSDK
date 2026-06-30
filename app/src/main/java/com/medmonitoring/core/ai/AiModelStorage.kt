package com.medmonitoring.core.ai

import android.content.Context
import java.io.File

/** Single source of truth for where GGUF model files live. */
object AiModelStorage {
    /**
     * App-private external storage — requires zero permissions on any Android version.
     *
     * Cross-app sharing was evaluated and rejected: the native loader (llama.cpp's
     * llama_model_load_from_file) requires a raw filesystem path it can fopen/mmap directly.
     * On Android 10+ scoped storage, reading another app's file by raw path is blocked for
     * every permission except MANAGE_EXTERNAL_STORAGE (the special "All files access" grant,
     * which requires a Settings-page round trip — bad UX, and the kind of permission Play
     * Store scrutinizes). So each of the 3 flavors downloads and keeps its own model copy.
     *
     * This directory survives `adb install -r` / normal app updates — it is only cleared by
     * a full uninstall or `pm clear`.
     */
    fun resolveDir(context: Context): File {
        return context.getExternalFilesDir("ai_models") ?: File(context.filesDir, "ai_models")
    }
}
