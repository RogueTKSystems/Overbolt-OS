package com.example.overbolt.network

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import com.example.overbolt.config.OverBoltBranding

/**
 * =========================================================================================
 * GITHUB RELEASES DIRECT IN-APP UPDATER (CHANNEL_DIRECT)
 * =========================================================================================
 *
 * [L3 Basic] Checks GitHub Releases so drivers can download and install newer APK builds directly
 * inside the app without hunting through browser tabs.
 * [L2 Intermediate] Queries `GET /repos/{owner}/{repo}/releases`, stages the APK into scoped app
 * cache (`cacheDir/updates/`), and hands off a `FileProvider` URI using `REQUEST_INSTALL_PACKAGES`.
 * [L1 Advanced] Evaluates all non-draft candidates by highest monotonic `versionCode` (then ISO
 * timestamp) and validates archive `packageName`, non-downgrade version, and SHA-256 signing certs
 * before invoking Android's system package installer.
 */
data class GitHubReleaseUpdateInfo(
    val repoSlug: String,
    val tagName: String,
    val releaseTitle: String,
    val publishedAt: String,
    val isPreRelease: Boolean,
    val releaseNotes: String,
    val releasePageUrl: String,
    val preferredApkName: String?,
    val preferredApkDownloadUrl: String?,
    val watchZpkDownloadUrl: String?,
    val remoteVersionCode: Int?,
    val remoteWatchVersionCode: Int? = null,
    val remoteWatchVersionName: String? = null,
    val currentVersionCode: Int,
    val currentVersionName: String,
    val isUpdateAvailable: Boolean,
    val isRemoteOlderThanInstalled: Boolean = false
)

sealed class GitHubUpdateUiState {
    data object Idle : GitHubUpdateUiState()
    data object Checking : GitHubUpdateUiState()
    data class Success(val info: GitHubReleaseUpdateInfo) : GitHubUpdateUiState()
    data class Error(val message: String) : GitHubUpdateUiState()
}

data class ApkCompatibilityResult(
    val isCompatible: Boolean,
    val isSignatureMismatch: Boolean = false,
    val errorMessage: String? = null,
    val archiveVersionCode: Long? = null,
    val archiveVersionName: String? = null
)

enum class ApkInstallLaunchOutcome {
    INSTALLER_LAUNCHED,
    NEEDS_UNKNOWN_SOURCES_PERMISSION
}

class GitHubReleaseUpdater {

    private val apiClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Normalizes either `"owner/repo"` or `"https://github.com/owner/repo(.git)"` into `"owner/repo"`.
     */
    fun normalizeRepoSlug(rawInput: String): String? {
        val cleaned = rawInput.trim()
            .replace(GITHUB_URL_PREFIX_REGEX, "")
            .replace(Regex("^github\\.com/", RegexOption.IGNORE_CASE), "")
            .removeSuffix(".git")
            .trim('/')
        val parts = cleaned.split("/").filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1]
        val valid = Regex("^[A-Za-z0-9._-]+$")
        if (!valid.matches(owner) || !valid.matches(repo)) return null
        return migrateLegacyRepoSlug("$owner/$repo")
    }

    suspend fun checkLatestRelease(
        rawRepoSlug: String,
        currentVersionCode: Int,
        currentVersionName: String
    ): Result<GitHubReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        if (!OverBoltBranding.allowUpdateChecker) {
            return@withContext Result.failure(
                IllegalStateException("Update checks and outbound release links are disabled in Unbranded Preview builds.")
            )
        }
        val slug = normalizeRepoSlug(rawRepoSlug)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Enter a valid GitHub repository as owner/repo (e.g. yourname/Overbolt-OS).")
            )

        runCatching {
            val apiUrl = "https://api.github.com/repos/$slug/releases?per_page=10"
            val request = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "OverBolt-OS-Android/$currentVersionName")
                .build()

            apiClient.newCall(request).execute().use { response ->
                when (response.code) {
                    404 -> error("Repository or releases not found for '$slug'. Confirm the repo is public and has at least one GitHub Release.")
                    403 -> error("GitHub API rate limit reached. Try again in a few minutes or open GitHub directly.")
                }
                if (!response.isSuccessful) {
                    error("GitHub API returned HTTP ${response.code}.")
                }
                val body = response.body?.string().orEmpty()
                val arr = JSONArray(body)
                if (arr.length() == 0) {
                    error("No GitHub Releases published yet for '$slug'. Push a commit to main to trigger the auto-build workflow.")
                }

                selectBestReleaseFromJsonArray(
                    repoSlug = slug,
                    arr = arr,
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName
                )
            }
        }
    }

    /**
     * Evaluates ALL non-draft releases returned by GitHub and picks the genuinely newest build
     * by highest parsed `versionCode`, breaking ties by newest ISO `published_at` timestamp
     * (rather than blindly picking index 0, which could be a stale pinned `latest` prerelease).
     */
    internal fun selectBestReleaseFromJsonArray(
        repoSlug: String,
        arr: JSONArray,
        currentVersionCode: Int,
        currentVersionName: String
    ): GitHubReleaseUpdateInfo {
        val versionCodeRegex = Regex(
            "(?:^|[^A-Za-z])versionCode\\s*(?:\\*\\*)?\\s*[:=]\\s*(?:\\*\\*)?\\s*(\\d+)",
            RegexOption.IGNORE_CASE
        )
        val tagBuildCodeRegex = Regex("-b(\\d+)$")
        val watchVersionCodeRegex = Regex(
            "watchVersionCode\\s*(?:\\*\\*)?\\s*[:=]\\s*(?:\\*\\*)?\\s*(\\d+)",
            RegexOption.IGNORE_CASE
        )
        val watchVersionNameRegex = Regex(
            "Watch Companion Version\\s*(?:\\*\\*)?\\s*:?\\s*(?:\\*\\*)?\\s*([^\\s(]+)",
            RegexOption.IGNORE_CASE
        )

        data class ReleaseCandidate(
            val info: GitHubReleaseUpdateInfo,
            val publishedAtIso: String
        )

        val candidates = mutableListOf<ReleaseCandidate>()
        for (i in 0 until arr.length()) {
            val release = arr.optJSONObject(i) ?: continue
            if (release.optBoolean("draft", false)) continue

            val tagName = release.optString("tag_name", "latest")
            val title = release.optString("name", tagName).ifBlank { tagName }
            val publishedAtIso = release.optString("published_at", "").ifBlank {
                release.optString("created_at", "")
            }
            val publishedAt = publishedAtIso.take(10)
            val isPreRelease = release.optBoolean("prerelease", false)
            val notes = release.optString("body", "").trim()
            val htmlUrl = release.optString("html_url", "https://github.com/$repoSlug/releases")

            val assets = release.optJSONArray("assets") ?: JSONArray()
            var releaseApk: Pair<String, String>? = null
            var debugApk: Pair<String, String>? = null
            var anyApk: Pair<String, String>? = null
            var watchZpkUrl: String? = null

            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (!url.startsWith("https://")) continue
                val lower = name.lowercase()
                when {
                    lower.endsWith(".apk") && lower.contains("release") -> releaseApk = name to url
                    lower.endsWith(".apk") && lower.contains("debug") -> debugApk = name to url
                    lower.endsWith(".apk") && anyApk == null -> anyApk = name to url
                    lower.endsWith(".zip") && lower.contains("zpk") -> watchZpkUrl = url
                }
            }
            val bestApk = releaseApk ?: debugApk ?: anyApk

            val remoteCode = versionCodeRegex.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: versionCodeRegex.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: tagBuildCodeRegex.find(tagName)?.groupValues?.getOrNull(1)?.toIntOrNull()

            val remoteWatchCode = watchVersionCodeRegex.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val watchNameMatch = watchVersionNameRegex.find(notes)
            val remoteWatchName = watchNameMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

            val isNewer = when {
                remoteCode != null -> remoteCode > currentVersionCode
                else -> {
                    val normalizedRemote = title.lowercase()
                    val normalizedLocal = currentVersionName.lowercase()
                    normalizedRemote.isNotBlank() && !normalizedRemote.contains(normalizedLocal)
                }
            }
            val isRemoteOlder = remoteCode != null && remoteCode < currentVersionCode

            candidates += ReleaseCandidate(
                info = GitHubReleaseUpdateInfo(
                    repoSlug = repoSlug,
                    tagName = tagName,
                    releaseTitle = title,
                    publishedAt = publishedAt,
                    isPreRelease = isPreRelease,
                    releaseNotes = notes.take(420),
                    releasePageUrl = htmlUrl,
                    preferredApkName = bestApk?.first,
                    preferredApkDownloadUrl = bestApk?.second,
                    watchZpkDownloadUrl = watchZpkUrl,
                    remoteVersionCode = remoteCode,
                    remoteWatchVersionCode = remoteWatchCode,
                    remoteWatchVersionName = remoteWatchName,
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName,
                    isUpdateAvailable = isNewer,
                    isRemoteOlderThanInstalled = isRemoteOlder
                ),
                publishedAtIso = publishedAtIso
            )
        }

        if (candidates.isEmpty()) {
            error("Only draft releases exist for '$repoSlug'.")
        }

        val best = candidates.maxWithOrNull { a, b ->
            val aHasApk = a.info.preferredApkDownloadUrl != null
            val bHasApk = b.info.preferredApkDownloadUrl != null
            if (aHasApk != bHasApk) return@maxWithOrNull aHasApk.compareTo(bHasApk)

            val codeA = a.info.remoteVersionCode ?: -1
            val codeB = b.info.remoteVersionCode ?: -1
            if (codeA != codeB) return@maxWithOrNull codeA.compareTo(codeB)

            val tsCmp = a.publishedAtIso.compareTo(b.publishedAtIso)
            if (tsCmp != 0) return@maxWithOrNull tsCmp

            // Prefer non-prerelease on tie
            (!a.info.isPreRelease).compareTo(!b.info.isPreRelease)
        } ?: candidates.first()

        return best.info
    }

    /**
     * Downloads a GitHub Release APK asset over HTTPS into `context.cacheDir/updates/`,
     * streaming progress (`0..100`) and validating APK/ZIP magic bytes before promoting.
     */
    suspend fun downloadApkToCache(
        context: Context,
        apkUrl: String,
        fileName: String,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkUrl.startsWith("https://")) {
                "Blocked non-HTTPS APK download URL."
            }
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile) old.delete()
            }

            val safeName = fileName.trim()
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "OverBolt-OS-update.apk" }
                .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
            val tempFile = File(updatesDir, "$safeName.part")
            val finalFile = File(updatesDir, safeName)

            val request = Request.Builder()
                .url(apkUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "OverBolt-OS-Android-Updater")
                .build()

            onProgress(0)
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("APK download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: error("Empty response body from release server.")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.fd.sync()
                    }
                }
            }

            if (tempFile.length() < 100_000L) {
                tempFile.delete()
                error("Downloaded file is too small (${tempFile.length()} bytes) to be a valid OverBolt OS APK.")
            }
            val header = ByteArray(2)
            tempFile.inputStream().use { it.read(header) }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                tempFile.delete()
                error("Downloaded file failed APK ZIP-container validation.")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                error("Failed to stage APK update in cache.")
            }
            onProgress(100)
            finalFile
        }
    }

    /**
     * Checks whether a downloaded APK can update the installed OverBolt OS build in place
     * (matching package ID, non-downgrade versionCode, and matching SHA-256 signing certificate).
     */
    fun checkApkUpdateCompatibility(context: Context, apkFile: File): ApkCompatibilityResult {
        if (!apkFile.exists()) {
            return ApkCompatibilityResult(
                isCompatible = false,
                errorMessage = "Downloaded APK is missing from cache. Tap Install Update to download again."
            )
        }
        val pm = context.packageManager
        val sigFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, sigFlags)
        } ?: return ApkCompatibilityResult(
            isCompatible = false,
            errorMessage = "Android could not parse the downloaded APK package header."
        )

        if (archiveInfo.packageName != context.packageName) {
            return ApkCompatibilityResult(
                isCompatible = false,
                errorMessage = "APK packageId '${archiveInfo.packageName}' does not match installed '${context.packageName}'."
            )
        }

        val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(sigFlags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, sigFlags)
        }

        val installedCode = PackageInfoCompat.getLongVersionCode(installedInfo)
        val archiveCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        if (archiveCode < installedCode) {
            return ApkCompatibilityResult(
                isCompatible = false,
                archiveVersionCode = archiveCode,
                archiveVersionName = archiveInfo.versionName,
                errorMessage = "Android blocks installing older build $archiveCode over newer installed build $installedCode."
            )
        }

        val installedSigs = extractSignerSha256Set(installedInfo)
        val archiveSigs = extractSignerSha256Set(archiveInfo)
        if (installedSigs.isNotEmpty() && archiveSigs.isNotEmpty() && (installedSigs intersect archiveSigs).isEmpty()) {
            val installedShort = installedSigs.firstOrNull()?.take(10) ?: "unknown"
            val archiveShort = archiveSigs.firstOrNull()?.take(10) ?: "unknown"
            return ApkCompatibilityResult(
                isCompatible = false,
                isSignatureMismatch = true,
                archiveVersionCode = archiveCode,
                archiveVersionName = archiveInfo.versionName,
                errorMessage = "Signing key mismatch (Installed key $installedShort... vs Release APK key $archiveShort...). Export your Full Vault Backup (.json) below, uninstall this build once, and install the new APK cleanly."
            )
        }

        return ApkCompatibilityResult(
            isCompatible = true,
            archiveVersionCode = archiveCode,
            archiveVersionName = archiveInfo.versionName
        )
    }

    /**
     * Launches Android's system package installer via FileProvider, or opens the system
     * "Install unknown apps" permission sheet if the user has not granted it yet.
     */
    fun launchSystemApkInstaller(context: Context, apkFile: File): Result<ApkInstallLaunchOutcome> = runCatching {
        require(apkFile.exists()) { "Staged update APK not found." }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            return@runCatching ApkInstallLaunchOutcome.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        ApkInstallLaunchOutcome.INSTALLER_LAUNCHED
    }

    fun isSelfApkInstallDeclared(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        pkgInfo.requestedPermissions?.contains(Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
    }.getOrDefault(false)

    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val rawSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return rawSigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02X".format(it) }
        }.toSet()
    }

    fun getInstalledSigningCertShort(context: Context): String? = runCatching {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, flags)
        }
        extractSignerSha256Set(info).firstOrNull()?.take(10)
    }.getOrNull()

    companion object {
        const val CURRENT_REPO_SLUG = "RogueTKSystems/Overbolt-OS"
        private val LEGACY_REPO_SLUGS = setOf(
            "RogueTK26/Overbolt-OS-Bolt-EV-Telemetry-Sentry-Tax-Arbitrage-Platform",
            "RogueTK26/Overbolt-OS",
            "RogueTKSystems/Overbolt-OS-Bolt-EV-Telemetry-Sentry-Tax-Arbitrage-Platform"
        )

        private val GITHUB_URL_PREFIX_REGEX =
            Regex("^https?://(?:www\\.)?github\\.com/", RegexOption.IGNORE_CASE)

        /**
         * Automatically remaps saved/legacy repository slugs or URLs to the current
         * `RogueTKSystems/Overbolt-OS` repo so existing devices keep finding updates with zero manual re-entry.
         */
        fun migrateLegacyRepoSlug(slug: String): String {
            val trimmed = slug.trim()
            if (trimmed.isEmpty()) return ""
            val cleaned = trimmed
                .replace(GITHUB_URL_PREFIX_REGEX, "")
                .replace(Regex("^github\\.com/", RegexOption.IGNORE_CASE), "")
                .removeSuffix(".git")
                .trim('/')
            return if (LEGACY_REPO_SLUGS.any { it.equals(cleaned, ignoreCase = true) }) {
                CURRENT_REPO_SLUG
            } else {
                trimmed
            }
        }
    }
}
