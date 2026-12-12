package local.goodlock.updatecontrol

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

internal object AutoWirelessDebugging {
    private const val RESTORE_OFF = "restore_wireless_off"
    private val running = AtomicBoolean(false)
    private fun preferences(context: Context) = context.getSharedPreferences("temporary_wireless", Context.MODE_PRIVATE)

    fun hasPendingRestore(context: Context) = preferences(context).getBoolean(RESTORE_OFF, false)

    private fun restore(context: Context) {
        if (hasPendingRestore(context)) {
            WirelessDebuggingControl.change(context, false)
            check(preferences(context).edit().remove(RESTORE_OFF).commit()) { "복원 기록을 저장하지 못했습니다." }
        }
    }

    fun recover(context: Context) {
        if (!running.compareAndSet(false, true)) return
        try { restore(context) } finally { running.set(false) }
    }

    fun <T> run(context: Context, block: (temporarilyEnabled: Boolean) -> T): T {
        check(running.compareAndSet(false, true)) { "다른 설정 작업이 진행 중입니다." }
        try {
            restore(context)
            val initiallyEnabled = checkNotNull(WirelessDebuggingControl.enabled(context)) { "무선 디버깅 상태를 읽지 못했습니다." }
            if (!initiallyEnabled) {
                check(UsbDebuggingControl.hasPermission(context)) { "디버깅 초기 권한 설정이 필요합니다." }
                check(WirelessDebuggingControl.hasWifiConnection(context)) { "Wi‑Fi에 연결해 주세요." }
            }
            return TemporaryToggle.run(initiallyEnabled,
                write = { WirelessDebuggingControl.change(context, it) },
                rememberRestore = {
                    check(preferences(context).edit().putBoolean(RESTORE_OFF, true).commit()) { "무선 디버깅 복원 기록을 저장하지 못했습니다." }
                },
                forgetRestore = {
                    check(preferences(context).edit().remove(RESTORE_OFF).commit()) { "복원 기록을 저장하지 못했습니다." }
                }) { block(!initiallyEnabled) }
        } finally {
            running.set(false)
        }
    }
}
