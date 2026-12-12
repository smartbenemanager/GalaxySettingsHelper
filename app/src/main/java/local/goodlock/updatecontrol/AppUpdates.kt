package local.goodlock.updatecontrol

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

class AppUpdateFileProvider : FileProvider()

internal data class AppUpdateAsset(val name: String, val size: Long, val digest: String)
internal data class AppUpdateRelease(val version: String, val notes: String, val asset: AppUpdateAsset)

internal object AppUpdates {
    private const val REPOSITORY = "smartbenemanager/GalaxySettingsHelper"
    private const val APK_DIRECTORY = "app-updates"
    private val versionPattern = Regex("[0-9]+(?:\\.[0-9]+){0,2}")
    private val digestPattern = Regex("sha256:[0-9a-fA-F]{64}")
    private val githubHosts = setOf(
        "api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"
    )

    @Suppress("DEPRECATION")
    fun latest(context: Context): AppUpdateRelease? {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        val release = request("https://api.github.com/repos/$REPOSITORY/releases/latest", "application/vnd.github+json") {
            JSONObject(it.bufferedReader(Charsets.UTF_8).readText())
        }
        val assets = release.getJSONArray("assets")
        val uploaded = (0 until assets.length()).mapNotNull { index ->
            val asset = assets.getJSONObject(index)
            if (asset.optString("state") != "uploaded") return@mapNotNull null
            AppUpdateAsset(asset.getString("name"), asset.optLong("size"), asset.optString("digest"))
        }
        val notes = if (release.isNull("body")) "" else release.getString("body").trim()
        return selectRelease(requireNotNull(installed.versionName), release.getString("tag_name"), notes, uploaded)
    }

    fun selectRelease(installed: String, tag: String, notes: String, assets: List<AppUpdateAsset>): AppUpdateRelease? {
        val version = tag.removePrefix("v")
        if (version == tag || compareVersions(version, installed) <= 0) return null
        val asset = assets.singleOrNull { it.name == "GalaxySettingsHelper-$version.apk" }
            ?: throw IOException("Missing APK for $tag")
        if (asset.size <= 0 || !digestPattern.matches(asset.digest)) throw IOException("Invalid APK metadata")
        return AppUpdateRelease(version, notes, asset)
    }

    private fun compareVersions(first: String, second: String): Int {
        fun parts(version: String): List<Int> {
            if (!versionPattern.matches(version)) throw IOException("Invalid app version")
            return version.split('.').map { it.toIntOrNull() ?: throw IOException("Invalid app version") }
        }
        val candidate = parts(first)
        val installed = parts(second)
        for (index in 0..2) {
            val order = candidate.getOrElse(index) { 0 }.compareTo(installed.getOrElse(index) { 0 })
            if (order != 0) return order
        }
        return 0
    }

    fun download(context: Context, release: AppUpdateRelease): File {
        val staging = File.createTempFile("app-update-", ".apk", context.cacheDir)
        try {
            val url = "https://github.com/$REPOSITORY/releases/download/v${release.version}/${release.asset.name}"
            request(url, "application/octet-stream") { input ->
                staging.outputStream().buffered().use { output -> copyVerified(input, output, release.asset) }
            }
            verifyApk(context, staging, release.version)
            val directory = File(context.cacheDir, APK_DIRECTORY)
            Files.createDirectories(directory.toPath())
            val destination = File(directory, release.asset.name)
            return Files.move(staging.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING).toFile()
        } finally {
            staging.delete()
        }
    }

    fun copyVerified(input: InputStream, output: OutputStream, asset: AppUpdateAsset) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("APK download interrupted")
            val count = input.read(buffer)
            if (count == -1) break
            total += count
            if (total > asset.size) throw IOException("APK exceeds release size")
            digest.update(buffer, 0, count)
            output.write(buffer, 0, count)
        }
        val expected = asset.digest.removePrefix("sha256:").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (total != asset.size || !MessageDigest.isEqual(digest.digest(), expected)) {
            throw IOException("APK does not match GitHub release digest or size")
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(context: Context, apk: File, version: String) {
        val manager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val candidate = manager.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("Invalid APK")
        val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val candidateSigners = candidate.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (candidate.packageName != installed.packageName || candidate.versionName != version ||
            candidate.longVersionCode <= installed.longVersionCode || installedSigners.isEmpty() ||
            candidateSigners != installedSigners
        ) throw IOException("APK package, version or signature does not match the installed app")
    }

    private fun <T> request(address: String, accept: String, read: (InputStream) -> T): T {
        var url = URL(address)
        repeat(5) {
            if (url.protocol != "https" || url.host !in githubHosts || url.port !in setOf(-1, 443) || url.userInfo != null) {
                throw IOException("Unexpected GitHub download address")
            }
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", accept)
                connection.setRequestProperty("User-Agent", "GalaxySettingsHelper")
                when (val status = connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect")
                        url = URL(url, location)
                    }
                    else -> throw IOException("GitHub returned HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many GitHub redirects")
    }
}
