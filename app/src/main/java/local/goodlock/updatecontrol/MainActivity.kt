package local.goodlock.updatecontrol

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import local.goodlock.updatecontrol.adb.AdbPairingRequiredException
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private data class OperationResult(val message: String, val cameraSound: CameraSoundState? = null)
    private data class PendingOperation(val automaticWireless: Boolean = true, val perform: (Int) -> OperationResult)

    private val main = Handler(Looper.getMainLooper())
    private lateinit var updateCard: LinearLayout
    private lateinit var updateStatus: TextView
    private lateinit var cameraCard: LinearLayout
    private lateinit var usbCard: LinearLayout
    private lateinit var usbToggle: Switch
    private lateinit var pairingCard: LinearLayout
    private lateinit var wirelessToggle: Switch
    private var statusToast: Toast? = null
    private lateinit var pairingButton: Button
    private lateinit var cameraToggle: Switch
    private lateinit var shareButton: Button
    private lateinit var appUpdateFlow: AppUpdateFlow
    private lateinit var preferences: SharedPreferences
    private var operationFuture: Future<*>? = null
    @Volatile private var pendingPort: CompletableFuture<Int>? = null
    private var busy = false
    private var rendering = false
    private var cameraSound: CameraSoundState? = null
    private var cameraDiscovery: LocalAdbDiscovery? = null
    private var cameraReadGeneration = 0
    private val cameraReadTimeout = Runnable {
        stopCameraRead()
        refresh()
    }

    private val cameraObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    private val packageListener = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = PackageControl.preferences(this)
        setContentView(createScreen())
        if (savedInstanceState == null) appUpdateFlow.checkOnLaunch()
        if (AutoWirelessDebugging.hasPendingRestore(applicationContext)) {
            busy = true
            PackageControl.worker.execute {
                val result = runCatching { AutoWirelessDebugging.recover(applicationContext) }
                main.post {
                    if (!isDestroyed) {
                        busy = false
                        result.exceptionOrNull()?.let { showStatus("무선 디버깅 복원에 실패했습니다. 직접 꺼 주세요.") }
                        refresh()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
            UpdatePackage.entries.forEach { addDataSchemeSpecificPart(it.id, android.os.PatternMatcher.PATTERN_LITERAL) }
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageListener, filter, RECEIVER_EXPORTED)
        else registerReceiver(packageListener, filter)
        contentResolver.registerContentObserver(Settings.System.getUriFor(CameraSoundState.SETTING_KEY), false, cameraObserver)
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, cameraObserver)
        contentResolver.registerContentObserver(Settings.Global.getUriFor(WirelessDebuggingControl.SETTING_KEY), false, cameraObserver)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        readCameraOnOpen()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::appUpdateFlow.isInitialized) appUpdateFlow.onWindowFocused()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == AppUpdateFlow.INSTALL_PERMISSION_REQUEST) appUpdateFlow.onInstallPermissionResult()
    }

    override fun onStop() {
        stopCameraRead()
        unregisterReceiver(packageListener)
        contentResolver.unregisterContentObserver(cameraObserver)
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        super.onStop()
    }

    override fun onDestroy() {
        appUpdateFlow.close()
        pendingPort?.cancel(false)
        operationFuture?.cancel(true)
        statusToast?.cancel()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun createScreen(): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(SURFACE)
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
            addView(content)
        }

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val appName = getString(R.string.app_name)
        content.append(label("", 25f, TEXT, bold = true).apply {
            text = SpannableString("$appName  v$version").apply {
                val start = appName.length
                setSpan(RelativeSizeSpan(0.52f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(MUTED), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.NORMAL), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        })
        updateCard = actionCard("업데이트 제어") { beginUpdateChange() }
        updateStatus = label("", 14f, ACCENT, bold = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        updateCard.addView(updateStatus)
        content.append(updateCard, 24)

        cameraCard = actionCard("카메라 무음") {
            beginCameraChange(cameraSound != CameraSoundState.MUTED)
        }
        cameraToggle = Switch(this).apply {
            contentDescription = "카메라 무음"
            minWidth = dp(52)
            minHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!rendering) beginCameraChange(checked)
            }
        }
        cameraCard.addView(cameraToggle)
        content.append(cameraCard, 10)

        usbCard = actionCard("USB 디버깅") {
            beginUsbChange(UsbDebuggingControl.enabled(this) != true)
        }
        usbToggle = Switch(this).apply {
            contentDescription = "USB 디버깅"
            minWidth = dp(52)
            minHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!rendering) beginUsbChange(checked)
            }
        }
        usbCard.addView(usbToggle)
        content.append(usbCard, 10)

        pairingCard = actionCard("무선 디버깅") {
            beginWirelessChange(WirelessDebuggingControl.enabled(this) != true)
        }
        pairingButton = button("페어링 필요", primary = false) { showPairingGuide() }.apply {
            textSize = 13f
            setPadding(dp(10), 0, dp(10), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        pairingCard.addView(pairingButton)
        wirelessToggle = Switch(this).apply {
            contentDescription = "무선 디버깅 켜기·끄기"
            minWidth = dp(52)
            minHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!rendering) beginWirelessChange(checked)
            }
        }
        pairingCard.addView(wirelessToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        content.append(pairingCard, 10)

        shareButton = button("앱 공유하기", primary = false) { shareApp() }
        content.append(shareButton, 14)
        val appUpdateButton = button("앱 업데이트 확인", primary = false) { appUpdateFlow.onClick() }.apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        appUpdateFlow = AppUpdateFlow(this, appUpdateButton, ::showStatus)
        content.append(appUpdateButton, 8)
        return scroll
    }

    private fun actionCard(title: String, action: () -> Unit): LinearLayout = card().apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(72)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(28, 35, 76, 181)),
            rounded(Color.WHITE, 18, BORDER), null)
        isFocusable = true
        setOnClickListener { action() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        addView(label(title, 17f, TEXT, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun refresh() {
        if (isDestroyed) return
        val paired = preferences.getBoolean(PackageControl.PAIRED, false)
        pairingButton.text = if (paired) "페어링됨" else "페어링 필요"
        pairingButton.contentDescription = if (paired) "페어링됨, 다시 페어링" else "페어링 필요, 페어링 시작"
        pairingButton.backgroundTintList = ColorStateList.valueOf(if (paired) ACCENT else SURFACE)
        pairingButton.setTextColor(if (paired) Color.WHITE else ACCENT)
        pairingButton.isEnabled = !busy
        pairingCard.isEnabled = !busy

        val localSound = readLocalCameraSound()
        cameraSound = localSound ?: cameraSound

        rendering = true
        try {
            val states = UpdatePackage.entries.map { PackageControl.enabled(this, it) }
            updateStatus.text = when {
                states.any { it == null } -> "설정 불가"
                states.all { it == true } -> "켜짐"
                states.all { it == false } -> "꺼짐"
                else -> "일부 켜짐"
            }
            updateStatus.setTextColor(if (states.all { it == true }) ACCENT else MUTED)
            updateCard.isEnabled = states.none { it == null } && paired && !busy
            updateCard.contentDescription = "업데이트 제어, ${updateStatus.text}"
            cameraToggle.isChecked = cameraSound == CameraSoundState.MUTED
            cameraToggle.isEnabled = paired && !busy
            cameraToggle.stateDescription = when (cameraSound) {
                CameraSoundState.MUTED -> "무음 켜짐"
                CameraSoundState.SOUND_ON -> "무음 꺼짐"
                CameraSoundState.DEFAULT -> "시스템 기본값"
                else -> "설정값 확인 불가"
            }
            cameraCard.isEnabled = paired && !busy
            val usbEnabled = UsbDebuggingControl.enabled(this)
            usbToggle.isChecked = usbEnabled == true
            usbToggle.stateDescription = when (usbEnabled) {
                true -> "켜짐"
                false -> "꺼짐"
                null -> "확인 불가"
            }
            usbToggle.isEnabled = usbEnabled != null && !busy
            usbCard.isEnabled = usbEnabled != null && !busy
            val wirelessEnabled = WirelessDebuggingControl.enabled(this)
            wirelessToggle.isChecked = wirelessEnabled == true
            wirelessToggle.stateDescription = when (wirelessEnabled) {
                true -> "켜짐"
                false -> "꺼짐"
                null -> "확인 불가"
            }
            wirelessToggle.isEnabled = wirelessEnabled != null && !busy
        } finally {
            rendering = false
        }
    }

    private fun readLocalCameraSound(): CameraSoundState? = runCatching {
        CameraSoundState.fromValue(Settings.System.getString(contentResolver, CameraSoundState.SETTING_KEY))
    }.getOrNull()

    private fun readCameraOnOpen() {
        // System settings can normally be read directly, even with wireless debugging off.
        if (readLocalCameraSound() != null || busy || cameraDiscovery != null ||
            !preferences.getBoolean(PackageControl.PAIRED, false)) return
        val generation = cameraReadGeneration
        cameraDiscovery = LocalAdbDiscovery(this, LocalAdbDiscovery.CONNECT) { port ->
            if (port != null && generation == cameraReadGeneration && cameraDiscovery != null) {
                cameraDiscovery?.close()
                cameraDiscovery = null
                main.removeCallbacks(cameraReadTimeout)
                PackageControl.worker.execute {
                    val state = runCatching { PackageControl.readCameraSound(applicationContext, port) }.getOrNull()
                    main.post {
                        if (!isDestroyed && generation == cameraReadGeneration) {
                            cameraSound = state
                            refresh()
                        }
                    }
                }
            }
        }.also { it.start() }
        main.postDelayed(cameraReadTimeout, 5_000)
        refresh()
    }

    private fun stopCameraRead() {
        cameraReadGeneration++
        main.removeCallbacks(cameraReadTimeout)
        cameraDiscovery?.close()
        cameraDiscovery = null
    }

    private fun requestPairing() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION)
        } else {
            startPairing()
        }
    }

    private fun showPairingGuide(renewal: Boolean = false) {
        val introduction = if (renewal) "Android에서 이전 페어링을 승인하지 않았습니다. 아래 단계로 다시 연결해 주세요.\n\n" else ""
        AlertDialog.Builder(this)
            .setTitle(if (renewal) "무선 디버깅 재페어링" else "페어링 방법")
            .setMessage(introduction + "1. 휴대전화를 Wi‑Fi에 연결\n\n" +
                "2. 무선 디버깅 켜고 들어가기\n\n" +
                "3. ‘페어링 코드로 기기 페어링’ 선택\n\n" +
                "4. 코드 창을 닫지 않고 알림창 내리기\n\n" +
                "5. 도우미 알림 펼쳐 6자리 코드 입력·전송")
            .setNegativeButton("나중에", null)
            .setPositiveButton("설정 열기") { _, _ -> requestPairing() }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != NOTIFICATION_PERMISSION) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startPairing()
        else showNotificationSettings()
    }

    private fun startPairing() {
        val notifications = getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled() || notifications.getNotificationChannel(PairingService.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            showNotificationSettings()
            return
        }
        startForegroundService(Intent(this, PairingService::class.java).setAction(PairingService.START))
        openWirelessDebugging()
    }

    private fun showNotificationSettings() {
        AlertDialog.Builder(this)
            .setMessage("무선 디버깅 화면을 열어 둔 채 페어링 코드를 입력하려면 알림을 허용하세요.")
            .setNegativeButton("닫기", null)
            .setPositiveButton("알림 설정") { _, _ ->
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            .show()
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            showStatus("먼저 설정 → 휴대전화 정보 → 소프트웨어 정보에서 빌드 번호를 7번 누르세요.")
            startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
        }
    }

    private fun openWirelessDebugging() {
        // Some devices expose a direct page. Samsung falls back to the developer options entry.
        try {
            startActivity(Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                    .putExtra(":settings:show_fragment_args", Bundle().apply {
                        putString(":settings:fragment_args_key", "toggle_adb_wireless")
                    }))
            } catch (_: ActivityNotFoundException) {
                openDeveloperOptions()
            }
        }
    }

    private fun beginUpdateChange() {
        if (busy) return
        val states = UpdatePackage.entries.map { PackageControl.enabled(this, it) }
        if (states.any { it == null }) {
            showStatus("두 업데이트 패키지가 모두 설치되어 있어야 변경할 수 있습니다.")
            refresh()
            return
        }
        val enabled = !states.all { it == true }
        refresh()
        val operation = PendingOperation { port ->
            PackageControl.changeUpdates(applicationContext, port, enabled)
            OperationResult("업데이트 ${if (enabled) "켜짐" else "꺼짐"}")
        }
        if (enabled) beginOperation(operation)
        else AlertDialog.Builder(this)
            .setTitle("업데이트 끄기")
            .setMessage(updateDisableMessage())
            .setNegativeButton("취소", null)
            .setPositiveButton("둘 다 끄기") { _, _ -> beginOperation(operation) }
            .show()
    }

    private fun updateDisableMessage(): CharSequence {
        val targets = UpdatePackage.entries.joinToString("\n\n") { "${it.title}\n${it.id}" }
        return SpannableString("다음 두 항목을 함께 끕니다.\n\n$targets\n\n" +
            "수동 업데이트 확인과 다운로드도 제한될 수 있습니다.").apply {
            UpdatePackage.entries.forEach { target ->
                val titleStart = indexOf(target.title)
                setSpan(StyleSpan(Typeface.BOLD), titleStart, titleStart + target.title.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val packageStart = indexOf(target.id)
                val packageEnd = packageStart + target.id.length
                setSpan(RelativeSizeSpan(0.85f), packageStart, packageEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(TypefaceSpan("monospace"), packageStart, packageEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun beginCameraChange(muted: Boolean) {
        refresh()
        if (WirelessDebuggingControl.enabled(this) == false && !UsbDebuggingControl.hasPermission(this)) {
            AlertDialog.Builder(this)
                .setTitle("무선 디버깅 필요")
                .setMessage("개발자 옵션에서 무선 디버깅을 켜고 돌아와 카메라 무음을 다시 선택해 주세요.")
                .setNegativeButton("나중에", null)
                .setPositiveButton("설정 열기") { _, _ -> openWirelessDebugging() }
                .show()
            return
        }
        val operation = PendingOperation { port ->
            val state = PackageControl.changeCameraSound(applicationContext, port, muted)
            OperationResult("카메라 무음 ${if (muted) "켜짐" else "꺼짐"}", state)
        }
        if (!muted) beginOperation(operation)
        else AlertDialog.Builder(this)
            .setTitle("카메라 무음 설정")
            .setMessage("갤럭시 카메라 셔터음 설정값을 무음으로 바꿉니다. 변경 후 카메라를 다시 열어 주세요.")
            .setNegativeButton("취소", null)
            .setPositiveButton("무음으로 변경") { _, _ -> beginOperation(operation) }
            .show()
    }

    private fun beginOperation(operation: PendingOperation) {
        if (busy) return
        stopCameraRead()
        busy = true
        statusToast?.cancel()
        statusToast = null
        refresh()
        executeOperation {
            if (operation.automaticWireless) AutoWirelessDebugging.run(applicationContext) { temporary ->
                operation.perform(findOperationPort(if (temporary) 30 else 5))
            } else operation.perform(findOperationPort(5))
        }
    }

    private fun beginUsbChange(enabled: Boolean) {
        if (busy) return
        refresh()
        if (!UsbDebuggingControl.hasPermission(this)) {
            showDebuggingPermissionSetup("USB 디버깅")
            return
        }
        stopCameraRead()
        statusToast?.cancel()
        busy = true
        refresh()
        executeOperation {
            UsbDebuggingControl.change(applicationContext, enabled)
            OperationResult("USB 디버깅 ${if (enabled) "켜짐" else "꺼짐"}")
        }
    }

    private fun showDebuggingPermissionSetup(feature: String) {
        val paired = preferences.getBoolean(PackageControl.PAIRED, false)
        AlertDialog.Builder(this)
            .setTitle("$feature 초기 설정")
            .setMessage("처음 한 번 권한 설정이 필요합니다.\n설정 후에는 앱에서 직접 켜고 끌 수 있습니다.")
            .setNegativeButton("닫기", null)
            .setPositiveButton(if (paired) "권한 설정" else "페어링") { _, _ ->
                if (paired) beginOperation(PendingOperation(automaticWireless = false) { port ->
                    PackageControl.grantUsbDebuggingPermission(applicationContext, port)
                    OperationResult("권한 설정됨. $feature 버튼을 다시 눌러 주세요.")
                }) else showPairingGuide()
            }
            .show()
    }

    private fun beginWirelessChange(enabled: Boolean) {
        if (busy) return
        refresh()
        if (!UsbDebuggingControl.hasPermission(this)) {
            showDebuggingPermissionSetup("무선 디버깅")
            return
        }
        val change = {
            stopCameraRead()
            statusToast?.cancel()
            busy = true
            refresh()
            executeOperation {
                WirelessDebuggingControl.change(applicationContext, enabled)
                OperationResult("무선 디버깅 ${if (enabled) "켜짐" else "꺼짐"}")
            }
        }
        if (enabled) change()
        else AlertDialog.Builder(this)
            .setTitle("무선 디버깅 끄기")
            .setMessage("무선 ADB 연결이 끊깁니다.\n페어링 기록은 유지됩니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("끄기") { _, _ -> change() }
            .show()
    }

    private fun findOperationPort(timeoutSeconds: Long): Int {
        val deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(timeoutSeconds)
        while (true) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            val port = discoverOperationPort(remaining) ?: break
            try {
                PackageControl.verifyConnection(applicationContext, port)
                return port
            } catch (_: ConnectException) {
                // The discovery cache can briefly report the port from the previous activation.
                val retryDelay = minOf(deadline - SystemClock.elapsedRealtime(), DISCOVERY_RETRY_DELAY_MS)
                if (retryDelay > 0) Thread.sleep(retryDelay)
            }
        }

        val request = CompletableFuture<Int>()
        pendingPort = request
        main.post {
            if (isDestroyed || isFinishing) request.cancel(false)
            else showPortFallback(request)
        }
        return try { request.get() } finally { pendingPort = null }
    }

    private fun discoverOperationPort(timeoutMillis: Long): Int? {
        val found = AtomicInteger(0)
        val ready = CountDownLatch(1)
        val search = LocalAdbDiscovery(applicationContext, LocalAdbDiscovery.CONNECT) { port ->
            if (port != null && found.compareAndSet(0, port)) ready.countDown()
        }
        try {
            search.start()
            return if (ready.await(timeoutMillis, TimeUnit.MILLISECONDS)) found.get() else null
        } finally { search.close() }
    }

    private fun showPortFallback(request: CompletableFuture<Int>) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "포트 번호"
        }
        val field = LinearLayout(this).apply {
            setPadding(dp(24), 0, dp(24), 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("무선 디버깅 포트")
            .setMessage("무선 디버깅을 찾지 못했습니다.\n\n무선 디버깅을 켜고 ‘IP 주소 및 포트’의 콜론 뒤 숫자를 입력하세요.")
            .setView(field)
            .setNegativeButton("취소", null)
            .setNeutralButton("개발자 옵션") { _, _ -> openDeveloperOptions() }
            .setPositiveButton("연결", null)
            .create()
        dialog.setOnDismissListener {
            if (!request.isDone) request.cancel(false)
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val port = input.text.toString().toIntOrNull()
            if (port == null || port !in 1..65535) input.error = "올바른 포트 번호를 입력하세요."
            else {
                request.complete(port)
                dialog.dismiss()
            }
        }
    }

    private fun executeOperation(perform: () -> OperationResult) {
        operationFuture = PackageControl.worker.submit {
            val result = runCatching { perform() }
            main.post {
                if (isDestroyed) return@post
                val completed = result.getOrNull()
                if (completed?.cameraSound != null) cameraSound = completed.cameraSound
                val failure = result.exceptionOrNull()
                if (failure is AdbPairingRequiredException) {
                    preferences.edit().putBoolean(PackageControl.PAIRED, false).apply()
                    finishChange()
                    if (!isFinishing && hasWindowFocus()) showPairingGuide(renewal = true)
                    else showStatus(failure.message.orEmpty())
                    return@post
                }
                val message = when (failure) {
                    null -> checkNotNull(completed).message
                    is CancellationException, is InterruptedException -> null
                    is IOException -> "연결 실패. 무선 디버깅을 확인하세요."
                    else -> failure.localizedMessage ?: "상태 변경에 실패했습니다."
                }
                if (message != null) showStatus(message)
                finishChange()
            }
        }
    }

    private fun finishChange() {
        busy = false
        refresh()
    }

    private fun showStatus(message: String) {
        statusToast?.cancel()
        statusToast = Toast.makeText(this, message,
            if (message.length > 40) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun shareApp() {
        shareButton.isEnabled = false
        PackageControl.worker.execute {
            val result = runCatching { AppShareProvider.prepareChooser(applicationContext) }
            main.post {
                if (isDestroyed) return@post
                shareButton.isEnabled = true
                val chooser = result.getOrNull()
                if (chooser == null) {
                    showStatus("공유할 앱 파일을 저장하지 못했습니다. 다시 시도해 주세요.")
                    return@post
                }
                try {
                    startActivity(chooser)
                } catch (_: ActivityNotFoundException) {
                    showStatus("공유 화면을 열 수 없습니다. 파일을 보낼 앱을 확인해 주세요.")
                } catch (_: SecurityException) {
                    showStatus("공유 화면을 열 수 없습니다. 다시 시도해 주세요.")
                }
            }
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Color.WHITE, 18, BORDER)
        setPadding(dp(16), dp(15), dp(16), dp(15))
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(value: String, primary: Boolean, action: () -> Unit) = Button(this).apply {
        text = value
        minHeight = dp(48)
        isAllCaps = false
        backgroundTintList = ColorStateList.valueOf(if (primary) ACCENT else SURFACE)
        setTextColor(if (primary) Color.WHITE else ACCENT)
        setOnClickListener { action() }
    }

    private fun LinearLayout.append(view: View, top: Int = 0) {
        addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        })
    }

    private fun rounded(color: Int, radius: Int, stroke: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val NOTIFICATION_PERMISSION = 10
        private const val DISCOVERY_RETRY_DELAY_MS = 250L
        private val SURFACE = Color.rgb(243, 245, 248)
        private val BORDER = Color.rgb(221, 228, 239)
        private val TEXT = Color.rgb(22, 34, 54)
        private val MUTED = Color.rgb(77, 91, 112)
        private val ACCENT = Color.rgb(35, 76, 181)
    }
}
