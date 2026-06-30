package com.medmonitoring.core.ai

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import java.io.File

/** Single source of truth for where GGUF model files live, shared by all 3 program flavors. */
object AiModelStorage {
    private const val TAG = "AiModelStorage"
    private const val SHARED_FOLDER_NAME = "AIModels"

    /**
     * Cross-app shared location when MANAGE_EXTERNAL_STORAGE is granted: all 3 flavors
     * (bloodpressure/sugarlevel/mood) read and write the same Downloads/AIModels folder,
     * so a model downloaded by one app is immediately usable by the others, and it survives
     * `adb install -r` / app reinstall since it lives outside any app-private directory.
     * Falls back to the per-app external files dir when the permission isn't granted yet —
     * never crashes, just logs a warning and uses app-private storage for that session.
     */
    fun resolveDir(context: Context): File {
        val canUseSharedStorage = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        return if (canUseSharedStorage) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SHARED_FOLDER_NAME)
        } else {
            Log.w(
                TAG,
                "MANAGE_EXTERNAL_STORAGE not granted (sdk=${Build.VERSION.SDK_INT}); " +
                    "falling back to app-private storage. Model will NOT be shared across apps " +
                    "and will NOT survive uninstall until the permission is granted."
            )
            context.getExternalFilesDir("ai_models") ?: File(context.filesDir, "ai_models")
        }
    }
}
