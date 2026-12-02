package org.standalones.concat.spike

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

internal fun hasLegacyWriteStoragePermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED
}

/**
 * Ensures [Manifest.permission.WRITE_EXTERNAL_STORAGE] is requested on Android 8.0–9 (API 26–28)
 * before writing public exports/photos/ZIPs, and runs immediately on API 29+ (scoped MediaStore).
 */
@Composable
internal fun rememberPublicStorageAction(
    context: Context,
    onDeniedFallback: () -> Unit = {},
    onGranted: () -> Unit,
): () -> Unit {
    val currentGranted by rememberUpdatedState(onGranted)
    val currentDenied by rememberUpdatedState(onDeniedFallback)
    var pendingAction by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val runNow = pendingAction
        pendingAction = false
        if (runNow) {
            if (granted) currentGranted() else currentDenied()
        }
    }
    return {
        if (hasLegacyWriteStoragePermission(context)) {
            currentGranted()
        } else {
            pendingAction = true
            launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}
