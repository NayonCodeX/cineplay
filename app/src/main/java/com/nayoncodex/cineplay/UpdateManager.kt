package com.nayoncodex.cineplay

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Auto-update: checks version.json in the GitHub repo, downloads the new APK
 * and opens the Android install prompt. The final Install tap is the user's
 * (Android rule — no silent installs).
 */
object UpdateManager {
    private const val VERSION_URL =
        "https://raw.githubusercontent.com/NayonCodeX/cineplay/main/version.json"

    fun check(activity: Activity, manual: Boolean) {
        val prefs = Prefs(activity)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.lastUpdateCheck < 6 * 3600_000L) return
        thread {
            try {
                val conn = URL(VERSION_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.setRequestProperty("User-Agent", "CinePlay")
                if (conn.responseCode != 200) throw Exception("HTTP " + conn.responseCode)
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                prefs.lastUpdateCheck = now // only a successful check starts the throttle
                val json = JSONObject(text)
                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "")
                val apkUrl = json.optString("apkUrl", "")
                val notes = json.optString("notes", "")
                val localCode = activity.packageManager
                    .getPackageInfo(activity.packageName, 0).versionCodeCompat()
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    if (Logic.isNewer(remoteCode, localCode) &&
                        apkUrl.startsWith("https://github.com/NayonCodeX/cineplay/")
                    ) {
                        showUpdateDialog(activity, remoteName, notes, apkUrl)
                    } else if (manual) {
                        Toast.makeText(activity, "আপনি সর্বশেষ ভার্সনেই আছেন", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) activity.runOnUiThread {
                    Toast.makeText(activity, "আপডেট চেক করা যায়নি — ইন্টারনেট দেখুন", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showUpdateDialog(activity: Activity, version: String, notes: String, apkUrl: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle("CinePlay আপডেট আছে — v$version")
            .setMessage(notes.ifBlank { "নতুন ভার্সন এসেছে। ডাউনলোড করবেন?" })
            .setPositiveButton("ডাউনলোড") { _, _ -> download(activity, apkUrl) }
            .setNegativeButton("পরে", null)
            .show()
    }

    private fun download(activity: Activity, apkUrl: String) {
        Toast.makeText(activity, "ডাউনলোড হচ্ছে…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val file = File(dir, "cineplay-update.apk")
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.inputStream.use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                if (file.length() < 100_000) throw Exception("file too small")
                activity.runOnUiThread {
                    if (!activity.isDestroyed && !activity.isFinishing) promptInstall(activity, file)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "ডাউনলোড ব্যর্থ — আবার চেষ্টা করুন", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun promptInstall(activity: Activity, file: File) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("ইনস্টলের অনুমতি লাগবে")
                .setMessage("CinePlay-কে \"অজানা অ্যাপ ইনস্টল\" অনুমতি দিন, তারপর আবার আপডেট চেক করুন। ডাউনলোড সেভ আছে।")
                .setPositiveButton("সেটিংস খুলুন") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.packageName)
                            )
                        )
                    } catch (e: Exception) { /* settings unavailable */ }
                }
                .setNegativeButton("পরে", null)
                .show()
            return
        }
        val uri = ApkProvider.uriFor(activity.packageName, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, "ইনস্টল স্ক্রিন খোলা যায়নি", Toast.LENGTH_LONG).show()
        }
    }
}

@Suppress("DEPRECATION")
fun android.content.pm.PackageInfo.versionCodeCompat(): Int =
    if (Build.VERSION.SDK_INT >= 28) longVersionCode.toInt() else versionCode
