package local.goodlock.updatecontrol

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import local.goodlock.updatecontrol.adb.AdbClient
import local.goodlock.updatecontrol.adb.AdbKey
import local.goodlock.updatecontrol.adb.PreferenceAdbKeyStore
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

internal enum class UpdatePackage(val id: String, val title: String) {
    SO_AGENT("com.sec.android.soagent", "SO Agent"),
    FOTA("com.wssyncmldm", "소프트웨어 업데이트"),
}

internal object PackageControl {
    const val PAIRED = "paired"
    const val PAIRING_STATUS = "pairing_status"

    // AOSP UserHandle.PER_USER_RANGE. Each Android profile has its own enabled state.
    private const val UID_RANGE_PER_USER = 100_000
    private const val MAX_OUTPUT = 8192
    private val exitCode = Regex("(?m)^__UPDATE_CONTROL_EXIT__([0-9]+)$")
    val worker = Executors.newSingleThreadExecutor()
    private var adbKey: AdbKey? = null

    fun preferences(context: Context) = context.getSharedPreferences("wireless_adb", Context.MODE_PRIVATE)

    @Synchronized
    fun key(context: Context): AdbKey {
        return adbKey ?: AdbKey(PreferenceAdbKeyStore(preferences(context)), "GalaxyUpdateControl")
            .also { adbKey = it }
    }

    @Suppress("DEPRECATION")
    fun enabled(context: Context, target: UpdatePackage): Boolean? = try {
        context.packageManager.getApplicationInfo(target.id, PackageManager.MATCH_DISABLED_COMPONENTS).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun change(context: Context, port: Int, target: UpdatePackage, enabled: Boolean) {
        val verb = if (enabled) "enable" else "disable-user"
        val user = Process.myUid() / UID_RANGE_PER_USER
        command(context, port, "pm $verb --user $user ${target.id}")
    }

    fun changeUpdates(context: Context, port: Int, enabled: Boolean) {
        UpdateGroupControl.change(enabled,
            read = { target -> PackageControl.enabled(context, target) },
            write = { target, value -> change(context, port, target, value) })
    }

    fun grantUsbDebuggingPermission(context: Context, port: Int) {
        val user = Process.myUid() / UID_RANGE_PER_USER
        command(context, port, "pm grant --user $user ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
        check(UsbDebuggingControl.hasPermission(context)) { "USB 디버깅 권한 설정을 확인하지 못했습니다." }
    }

    fun readCameraSound(context: Context, port: Int): CameraSoundState {
        val user = Process.myUid() / UID_RANGE_PER_USER
        val value = command(context, port, "settings --user $user get system ${CameraSoundState.SETTING_KEY}")
        return CameraSoundState.fromValue(value.takeUnless { it == "null" })
    }

    fun changeCameraSound(context: Context, port: Int, muted: Boolean): CameraSoundState {
        val user = Process.myUid() / UID_RANGE_PER_USER
        val value = if (muted) 0 else 1
        command(context, port, "settings --user $user put system ${CameraSoundState.SETTING_KEY} $value")
        val state = readCameraSound(context, port)
        check(state == if (muted) CameraSoundState.MUTED else CameraSoundState.SOUND_ON) {
            "변경 후 카메라 셔터음 설정값이 일치하지 않습니다."
        }
        return state
    }

    fun verifyConnection(context: Context, port: Int) = withConnection(context, port) { Unit }

    private fun <T> withConnection(context: Context, port: Int, action: (AdbClient) -> T): T =
        AdbClient(port, key(context)).use { adb ->
            adb.connect()
            action(adb)
        }

    private fun command(context: Context, port: Int, command: String): String {
        val output = ByteArrayOutputStream()

        withConnection(context, port) { adb ->
            adb.shellCommand("$command 2>&1; printf '\\n__UPDATE_CONTROL_EXIT__%s\\n' \"\$?\"") { bytes ->
                check(output.size() + bytes.size <= MAX_OUTPUT) { "명령 응답이 너무 깁니다." }
                output.write(bytes)
            }
        }

        val response = output.toString(Charsets.UTF_8.name())
        val result = exitCode.find(response)
        val summary = response.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        check(result?.groupValues?.get(1) == "0") { summary ?: "명령 실행 결과를 확인하지 못했습니다." }
        return response.substringBefore("__UPDATE_CONTROL_EXIT__").trim()
    }
}
