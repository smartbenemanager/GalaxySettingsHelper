package local.goodlock.updatecontrol

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings

internal object WirelessDebuggingControl {
    const val SETTING_KEY = "adb_wifi_enabled"

    fun enabled(context: Context): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, SETTING_KEY, 0) == 1
    }.getOrNull()

    @Suppress("DEPRECATION")
    fun hasWifiConnection(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.allNetworks.any { network ->
            connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    fun change(context: Context, enabled: Boolean) {
        check(UsbDebuggingControl.hasPermission(context)) { "디버깅 초기 권한 설정이 필요합니다." }
        if (enabled) check(hasWifiConnection(context)) { "Wi‑Fi에 연결해 주세요." }
        check(Settings.Global.putInt(context.contentResolver, SETTING_KEY, if (enabled) 1 else 0)) {
            "무선 디버깅 설정을 저장하지 못했습니다."
        }
        check(WirelessDebuggingControl.enabled(context) == enabled) { "무선 디버깅 설정을 확인하지 못했습니다." }
    }
}
