package local.goodlock.updatecontrol

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Runs against the installed app and its real provider without sending a file. */
@Suppress("DEPRECATION")
class ShareChecks : Instrumentation() {
    private var checkUsb = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        checkUsb = arguments?.getString("usb") == "true"
        start()
    }

    override fun onStart() {
        try {
            if (checkUsb) UsbDebuggingChecks.verify(targetContext) else verify()
            finish(Activity.RESULT_OK, Bundle().apply { putString("result", if (checkUsb) "USB debugging changed with wireless debugging disabled, original state restored" else "APK/ZIP files, system chooser, Kakao routing and read-only grants passed") })
        } catch (failure: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("failure", failure.stackTraceToString()) })
        }
    }

    private fun verify() {
        val app = targetContext
        val resolver = app.contentResolver
        val source = File(app.applicationInfo.sourceDir)
        val sourceHash = source.inputStream().use(::digest)
        listOf(false, true).forEach { asZip ->
            val send = AppShareProvider.prepareSendIntent(app, asZip)
            val mime = if (asZip) AppShareProvider.ZIP_MIME else AppShareProvider.APK_MIME
            val uri = checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            check(send.action == Intent.ACTION_SEND && send.type == mime)
            check(uri.lastPathSegment!!.endsWith(if (asZip) ".zip" else ".apk"))
            check(send.clipData!!.getItemAt(0).uri == uri)
            check(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            check(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0)
            check(send.getStringExtra(Intent.EXTRA_TEXT) == null)
            check(resolver.getType(uri) == mime)
            resolver.query(uri, null, null, null, null)!!.use { cursor ->
                check(cursor.moveToFirst())
                check(cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) == uri.lastPathSegment)
                check(cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)) == source.length())
            }
            resolver.openInputStream(uri)!!.use { check(digest(it).contentEquals(sourceHash)) }
            check(runCatching { resolver.openFileDescriptor(uri, "w")?.use {} }.isFailure)
            val unrelated = uri.buildUpon().path("/wireless_adb.xml").build()
            check(runCatching { resolver.openInputStream(unrelated)?.use {} }.isFailure)
        }

        val chooser = AppShareProvider.prepareChooser(app)
        check(chooser.action == Intent.ACTION_CHOOSER)
        val apk = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        check(apk.type == AppShareProvider.APK_MIME && apk.component == null && apk.`package` == null)
        val manager = app.packageManager
        val available = manager.queryIntentActivities(
            Intent(Intent.ACTION_SEND).setType(AppShareProvider.ZIP_MIME).setPackage(AppShareProvider.KAKAO_PACKAGE),
            PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.enabled && it.activityInfo.exported }
        val initial = chooser.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS)
        check((initial != null) == available)
        if (available) {
            val zip = initial!!.single() as Intent
            check(zip.type == AppShareProvider.ZIP_MIME && zip.`package` == AppShareProvider.KAKAO_PACKAGE)
            check(zip.component!!.packageName == AppShareProvider.KAKAO_PACKAGE)
            check(zip.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.lastPathSegment!!.endsWith(".zip"))
            check(zip.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
        val excluded = chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS)?.toList().orEmpty()
        manager.queryIntentActivities(Intent(apk).setPackage(AppShareProvider.KAKAO_PACKAGE),
            PackageManager.MATCH_DEFAULT_ONLY).forEach {
            check(ComponentName(it.activityInfo.packageName, it.activityInfo.name) in excluded)
        }
        check(excluded.all { (it as ComponentName).packageName == AppShareProvider.KAKAO_PACKAGE })
        val noKakao = AppShareProvider.createChooser(apk, null, emptyArray())
        check(!noKakao.hasExtra(Intent.EXTRA_INITIAL_INTENTS) && !noKakao.hasExtra(Intent.EXTRA_EXCLUDE_COMPONENTS))
        val component = ComponentName(AppShareProvider.KAKAO_PACKAGE, "test.ShareActivity")
        val zip = AppShareProvider.prepareSendIntent(app, true).setComponent(component).setPackage(AppShareProvider.KAKAO_PACKAGE)
        val routed = AppShareProvider.createChooser(apk, zip, arrayOf(component))
        check((routed.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS)!!.single() as Intent).component == component)
        check(routed.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS)!!.single() == component)
    }

    private fun digest(input: InputStream): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65_536)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
        return hash.digest()
    }
}
