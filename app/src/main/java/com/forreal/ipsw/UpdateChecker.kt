package com.forreal.ipsw

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdate(
    val currentVersion: String,
    val latestVersion: String,
    val apkUrl: String,
    val releaseUrl: String,
    val changelog: String
) {
    val available: Boolean
        get() = UpdateChecker.compareVersions(latestVersion, currentVersion) > 0
}

object UpdateChecker {
    private const val RELEASE_API =
        "https://api.github.com/repos/AvoluProject/IPSW-Explorer/releases/latest"

    fun fetch(context: Context): AppUpdate {
        val current = context.packageManager
            .getPackageInfo(context.packageName, 0)
            .versionName ?: "0.0"

        val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "IPSW-Explorer-UpdateChecker")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }

        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(body).optString("message") }.getOrNull()
                error("GitHub API ($code): ${message?.takeIf { it.isNotBlank() } ?: "permintaan gagal"}")
            }

            val release = JSONObject(body)
            val assets = release.optJSONArray("assets")
                ?: error("Rilis terbaru belum memiliki APK.")
            var apkUrl: String? = null
            var version: String? = null

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val match = Regex("^IPSW-Explorer-(.+)-arm64\\.apk$", RegexOption.IGNORE_CASE)
                    .matchEntire(name) ?: continue
                val download = asset.optString("browser_download_url")
                if (download.startsWith("https://github.com/")) {
                    version = match.groupValues[1]
                    apkUrl = download
                    break
                }
            }

            AppUpdate(
                currentVersion = current,
                latestVersion = version ?: error("APK ARM64 tidak ditemukan di rilis terbaru."),
                apkUrl = apkUrl ?: error("Tautan APK tidak tersedia."),
                releaseUrl = release.optString("html_url").takeIf { it.startsWith("https://github.com/") }
                    ?: "https://github.com/AvoluProject/IPSW-Explorer/releases/latest",
                changelog = release.optString("body").take(3500)
            )
        } finally {
            connection.disconnect()
        }
    }

    fun compareVersions(left: String, right: String): Int {
        val a = left.trim().split(Regex("[.+_-]"))
        val b = right.trim().split(Regex("[.+_-]"))
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i).orEmpty()
            val y = b.getOrNull(i).orEmpty()
            val xn = x.toLongOrNull()
            val yn = y.toLongOrNull()
            val comparison = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y, true)
            if (comparison != 0) return comparison
        }
        return 0
    }
}
