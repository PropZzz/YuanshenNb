package app.shixu.feature.capture

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

object OverlayPermissionHelper {
    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)
    fun settingsIntent(context: Context): Intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
    fun enabled(context: Context): Boolean = context.getSharedPreferences("quick_capture", Context.MODE_PRIVATE).getBoolean("enabled", false)
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("quick_capture", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
    }
}
