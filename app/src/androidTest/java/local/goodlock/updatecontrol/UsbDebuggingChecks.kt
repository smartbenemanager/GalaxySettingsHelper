package local.goodlock.updatecontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.io.File

/** Runs inside the target app, so USB can be restored even while the PC is disconnected. */
internal object UsbDebuggingChecks {
    fun verify(app: Context) {
        val report = JSONObject()
        val output = File(app.getExternalFilesDir(null), "usb-debugging-check.json")
        val original = checkNotNull(UsbDebuggingControl.enabled(app))
        val wifi = Settings.Global.getInt(app.contentResolver, "adb_wifi_enabled", 0)
        report.put("usbBefore", original).put("wifiBefore", wifi)
        check(wifi == 0) { "Run with wireless debugging already disabled" }
        check(UsbDebuggingControl.hasPermission(app)) { "Initial permission missing" }
        output.writeText(report.put("status", "running").toString())
        try {
            // First verify the write permission without changing the USB state.
            UsbDebuggingControl.change(app, original)
            UsbDebuggingControl.change(app, false)
            SystemClock.sleep(1000)
            check(UsbDebuggingControl.enabled(app) == false)
            check(Settings.Global.getInt(app.contentResolver, "adb_wifi_enabled", 0) == 0)
            report.put("bothDisabled", true)
            UsbDebuggingControl.change(app, true)
            SystemClock.sleep(1000)
            check(UsbDebuggingControl.enabled(app) == true)
            check(Settings.Global.getInt(app.contentResolver, "adb_wifi_enabled", 0) == 0)
            report.put("enabledWithoutWireless", true).put("status", "passed")
        } catch (failure: Throwable) {
            report.put("status", "failed").put("error", failure.stackTraceToString())
            throw failure
        } finally {
            try {
                UsbDebuggingControl.change(app, original)
                report.put("restored", UsbDebuggingControl.enabled(app) == original)
            } finally {
                output.writeText(report.toString(2))
            }
        }
        val icon = app.packageManager.getApplicationIcon(app.packageName)
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        File(app.getExternalFilesDir(null), "launcher-icon.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
