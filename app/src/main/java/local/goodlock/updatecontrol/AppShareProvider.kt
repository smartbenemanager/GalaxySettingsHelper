package local.goodlock.updatecontrol

import android.content.ContentProvider
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Exposes only the prepared app copy, with temporary read permission from the share intent. */
class AppShareProvider : ContentProvider() {
    override fun onCreate() = true

    private fun sharedFile(uri: Uri): File {
        val app = checkNotNull(context)
        require(uri == shareUri(app, asZip = true) || uri == shareUri(app, asZip = false)) { "Unknown URI" }
        return File(File(app.filesDir, "shared"), checkNotNull(uri.lastPathSegment))
    }

    override fun getType(uri: Uri): String {
        sharedFile(uri)
        return if (uri.lastPathSegment?.endsWith(".zip") == true) ZIP_MIME else APK_MIME
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = sharedFile(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        return ParcelFileDescriptor.open(sharedFile(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    companion object {
        const val ZIP_MIME = "application/zip"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val KAKAO_PACKAGE = "com.kakao.talk"

        @Suppress("DEPRECATION")
        fun prepareChooser(context: Context): Intent {
            val apk = prepareSendIntent(context, asZip = false)
            val manager = context.packageManager
            val apkHandlers = manager.queryIntentActivities(
                Intent(apk).setPackage(KAKAO_PACKAGE), PackageManager.MATCH_DEFAULT_ONLY)
            val zipHandlers = manager.queryIntentActivities(
                Intent(Intent.ACTION_SEND).setType(ZIP_MIME).setPackage(KAKAO_PACKAGE),
                PackageManager.MATCH_DEFAULT_ONLY).filter { it.activityInfo.exported && it.activityInfo.enabled }
            val excluded = (apkHandlers + zipHandlers).map {
                ComponentName(it.activityInfo.packageName, it.activityInfo.name)
            }.distinct().toTypedArray()
            val zip = zipHandlers.firstOrNull()?.let {
                prepareSendIntent(context, asZip = true)
                    .setComponent(ComponentName(it.activityInfo.packageName, it.activityInfo.name))
                    .setPackage(KAKAO_PACKAGE)
            }
            return createChooser(apk, zip, excluded)
        }

        fun createChooser(apk: Intent, kakaoZip: Intent?, excluded: Array<ComponentName>): Intent =
            Intent.createChooser(apk, "갤럭시 설정 도우미 앱 공유").apply {
                // Keep KakaoTalk's ordinary APK and Direct Share routes out of the sheet.
                if (excluded.isNotEmpty()) putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excluded)
                if (kakaoZip != null) putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(kakaoZip))
            }

        fun prepareSendIntent(context: Context, asZip: Boolean): Intent {
            val uri = prepareShare(context, asZip)
            return Intent(Intent.ACTION_SEND)
                .setType(if (asZip) ZIP_MIME else APK_MIME)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TITLE, "갤럭시 설정 도우미 앱 공유")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newUri(context.contentResolver, uri.lastPathSegment, uri) }
        }

        @Suppress("DEPRECATION")
        private fun shareUri(context: Context, asZip: Boolean): Uri {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
            val extension = if (asZip) "zip" else "apk"
            return Uri.parse("content://${context.packageName}.share/GalaxySettingsHelper-$version.$extension")
        }

        @Synchronized
        fun prepareShare(context: Context, asZip: Boolean): Uri {
            check(context.applicationInfo.splitSourceDirs.isNullOrEmpty()) {
                "분할 설치된 앱은 APK 한 개로 공유할 수 없습니다."
            }
            val uri = shareUri(context, asZip)
            val directory = File(context.filesDir, "shared")
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create share directory")
            val destination = File(directory, checkNotNull(uri.lastPathSegment))
            val staging = File.createTempFile("share-", ".zip", directory)
            try {
                // Match the other local apps: retain the signed APK bytes under a ZIP extension.
                File(context.applicationInfo.sourceDir).inputStream().use { input ->
                    staging.outputStream().use { output -> input.copyTo(output) }
                }
                if (!staging.renameTo(destination)) throw IOException("Could not save shared ZIP")
            } finally {
                staging.delete()
            }
            return uri
        }
    }
}
