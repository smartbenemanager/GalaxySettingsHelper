package local.goodlock.updatecontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import local.goodlock.updatecontrol.adb.AdbInvalidPairingCodeException
import local.goodlock.updatecontrol.adb.AdbPairingClient
import java.util.concurrent.Executors

internal class PairingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var notifications: NotificationManager
    private var discovery: LocalAdbDiscovery? = null
    private var pairingPort: Int? = null
    private var pairing = false
    private var pendingCode: String? = null
    private var finished = false

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "무선 디버깅 페어링", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> startSearch()
            SUBMIT -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.toString()?.trim()
                submit(code)
            }
            CANCEL -> finish("페어링을 취소했습니다.", showResult = false)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startSearch() {
        if (discovery != null || pairing || finished) return
        notifications.cancel(RESULT_ID)
        setStatus(SEARCHING)
        startForeground(NOTIFICATION_ID, notification(SEARCHING, canReply = true))
        main.postDelayed({ finish("페어링 대기 시간이 만료되었습니다.") }, 150_000)
        discovery = LocalAdbDiscovery(this, LocalAdbDiscovery.PAIRING) { port ->
            pairingPort = port
            if (!pairing && !finished) {
                val code = pendingCode
                if (port != null && code != null) {
                    pendingCode = null
                    submit(code)
                    return@LocalAdbDiscovery
                }
                val message = if (port == null) SEARCHING else "숫자 창을 닫지 말고 ‘6자리 코드 입력’을 눌러 입력 후 보내세요."
                setStatus(message)
                notifications.notify(NOTIFICATION_ID, notification(message, canReply = true))
            }
        }.also { it.start() }
    }

    private fun submit(reply: String?) {
        if (pairing || finished) return
        val code = reply.orEmpty().replace(" ", "")
        if (!code.matches(Regex("[0-9]{6}"))) {
            val hint = "페어링 창에 표시된 6자리 숫자만 입력하고 보내세요."
            notifications.notify(NOTIFICATION_ID, notification(hint, canReply = true))
            return
        }
        val port = pairingPort
        if (port == null) {
            pendingCode = code
            val message = "연결을 찾는 중입니다. ‘페어링 코드로 기기 페어링’ 숫자 창을 열어 두세요."
            setStatus(message)
            notifications.notify(NOTIFICATION_ID, notification(message, canReply = true))
            return
        }

        pairing = true
        val message = "페어링 중…"
        setStatus(message)
        notifications.notify(NOTIFICATION_ID, notification(message))
        worker.execute {
            val result = runCatching { AdbPairingClient(port, code, PackageControl.key(this)).use { it.start() } }
            main.post {
                if (finished) return@post
                val failure = result.exceptionOrNull()
                if (result.getOrDefault(false)) {
                    PackageControl.preferences(this).edit().putBoolean(PackageControl.PAIRED, true).apply()
                    finish("페어링 완료")
                } else {
                    if (failure != null && failure !is AdbInvalidPairingCodeException) {
                        Log.w("PairingService", "Local ADB pairing failed", failure)
                    }
                    pairing = false
                    val retry = "연결하지 못했습니다. 숫자 창을 다시 열고 새 6자리 코드를 입력해 주세요."
                    setStatus(retry)
                    notifications.notify(NOTIFICATION_ID, notification(retry, canReply = true))
                }
            }
        }
    }

    private fun setStatus(message: String) {
        PackageControl.preferences(this).edit().putString(PackageControl.PAIRING_STATUS, message).apply()
    }

    private fun finish(message: String, showResult: Boolean = true) {
        if (finished) return
        finished = true
        setStatus(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (showResult) notifications.notify(RESULT_ID, notification(message, result = true))
        stopSelf()
    }

    override fun onTimeout(startId: Int) {
        finish("페어링 대기 시간이 만료되었습니다.")
    }

    override fun onDestroy() {
        finished = true
        discovery?.close()
        main.removeCallbacksAndMessages(null)
        worker.shutdown()
        super.onDestroy()
    }

    private fun notification(message: String, canReply: Boolean = false, result: Boolean = false): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pairing)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setOngoing(!result)
            .setAutoCancel(result)
            .setOnlyAlertOnce(!canReply)

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (canReply) {
            val reply = PendingIntent.getService(this, 1, Intent(this, PairingService::class.java).setAction(SUBMIT), PendingIntent.FLAG_MUTABLE)
            val actionLabel = "6자리 코드 입력"
            val inputLabel = "페어링 창의 6자리 숫자"
            builder.addAction(Notification.Action.Builder(null, actionLabel, reply)
                .addRemoteInput(RemoteInput.Builder(CODE).setLabel(inputLabel).build())
                .build())
        }
        if (!result) {
            val cancel = PendingIntent.getService(this, 2, Intent(this, PairingService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, "취소", cancel).build())
        }
        return builder.build()
    }

    companion object {
        const val START = "local.goodlock.updatecontrol.START_PAIRING"
        private const val SUBMIT = "local.goodlock.updatecontrol.SUBMIT_CODE"
        private const val CANCEL = "local.goodlock.updatecontrol.CANCEL_PAIRING"
        private const val CODE = "pairing_code"
        const val CHANNEL = "pairing"
        private const val NOTIFICATION_ID = 1
        private const val RESULT_ID = 2
        private const val SEARCHING = "① 무선 디버깅 글자 누르기 → ② 페어링 코드로 기기 페어링 → ③ 이 알림에서 6자리 코드 입력"
    }
}
