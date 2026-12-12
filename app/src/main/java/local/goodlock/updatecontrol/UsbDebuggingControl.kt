package local.goodlock.updatecontrol

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/** After a one-time ADB permission grant, this works without either ADB transport. */
internal object UsbDebuggingControl {
    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun enabled(context: Context): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED) == 1
    }.getOrNull()

    fun change(context: Context, enabled: Boolean) {
        check(hasPermission(context)) { "USB 디버깅 초기 권한 설정이 필요합니다." }
        check(Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, if (enabled) 1 else 0)) {
            "USB 디버깅 설정을 저장하지 못했습니다."
        }
        check(UsbDebuggingControl.enabled(context) == enabled) { "USB 디버깅 설정을 확인하지 못했습니다." }
    }
}
