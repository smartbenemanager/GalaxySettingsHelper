package local.goodlock.updatecontrol

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Button
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

internal class AppUpdateFlow(
    private val activity: Activity,
    private val button: Button,
    private val showStatus: (String) -> Unit,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private var available: AppUpdateRelease? = null
    private var offerOnFocus = false
    private var permissionRequest: AppUpdateRelease? = null
    private var installerFile: File? = null

    fun checkOnLaunch() = check(manual = false)

    fun onClick() {
        val release = available
        if (release == null) check(manual = true) else showRelease(release)
    }

    fun onWindowFocused() {
        if (!activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed) return
        installerFile?.let { apk ->
            installerFile = null
            openInstaller(apk)
            return
        }
        if (offerOnFocus) available?.let(::showRelease)
    }

    fun onInstallPermissionResult() {
        val release = permissionRequest ?: return
        permissionRequest = null
        if (activity.packageManager.canRequestPackageInstalls()) download(release)
        else showStatus("이 앱의 설치 권한을 허용하면 업데이트할 수 있습니다.")
    }

    fun close() {
        worker.shutdownNow()
    }

    private fun check(manual: Boolean) = runTask("앱 업데이트 확인 중…", AppUpdates::latest) { result ->
        if (result.isFailure) {
            if (manual) showStatus("앱 업데이트를 확인하지 못했습니다. 다시 시도해 주세요.")
        } else {
            available = result.getOrNull()
            offerOnFocus = available != null
            if (manual && available == null) showStatus("설치된 앱이 최신 버전입니다.")
            onWindowFocused()
        }
    }

    private fun showRelease(release: AppUpdateRelease) {
        offerOnFocus = false
        val notes = release.notes.ifBlank { "이 버전에 등록된 변경 이력이 없습니다." }
        val message = if (activity.packageManager.canRequestPackageInstalls()) notes else
            "$notes\n\n처음 업데이트할 때는 Android 설정에서 ‘이 출처 허용’을 켜 주세요."
        AlertDialog.Builder(activity)
            .setTitle("앱 새 버전 ${release.version}")
            .setMessage(message)
            .setNegativeButton("나중에", null)
            .setPositiveButton("업데이트") { _, _ -> startUpdate(release) }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun startUpdate(release: AppUpdateRelease) {
        if (activity.packageManager.canRequestPackageInstalls()) {
            download(release)
            return
        }
        val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.packageName, null))
        try {
            permissionRequest = release
            activity.startActivityForResult(settings, INSTALL_PERMISSION_REQUEST)
        } catch (_: ActivityNotFoundException) {
            permissionRequest = null
            showStatus("앱 설치 권한 설정 화면을 열 수 없습니다.")
        } catch (_: SecurityException) {
            permissionRequest = null
            showStatus("이 기기에서 앱 설치 권한을 변경할 수 없습니다.")
        }
    }

    private fun download(release: AppUpdateRelease) = runTask(
        "업데이트 다운로드 중…", { context -> AppUpdates.download(context, release) }
    ) { result ->
        val apk = result.getOrNull()
        if (apk == null) {
            available = null
            showStatus("업데이트 파일을 다운로드하거나 검증하지 못했습니다.")
        } else {
            installerFile = apk
            onWindowFocused()
        }
    }

    private fun openInstaller(apk: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.update", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, AppShareProvider.APK_MIME)
            clipData = ClipData.newUri(activity.contentResolver, apk.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
        val installer = activity.packageManager.queryIntentActivities(intent, flags).firstOrNull()?.activityInfo
        if (installer == null) {
            showStatus("이 기기에 Android 패키지 설치 프로그램이 없습니다.")
            return
        }
        intent.component = ComponentName(installer.packageName, installer.name)
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showStatus("Android 설치 화면을 열지 못했습니다.")
        } catch (_: SecurityException) {
            showStatus("Android 설치 화면을 열지 못했습니다.")
        }
    }

    private fun <T> runTask(
        title: String,
        action: (Context) -> T,
        complete: (Result<T>) -> Unit,
    ) {
        if (!button.isEnabled) return
        button.isEnabled = false
        button.text = title
        val app = activity.applicationContext
        worker.execute {
            val result = runCatching { action(app) }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                complete(result)
                button.text = available?.let { "앱 업데이트 ${it.version}" } ?: "앱 업데이트 확인"
                button.isEnabled = true
            }
        }
    }

    companion object {
        const val INSTALL_PERMISSION_REQUEST = 11
    }
}
