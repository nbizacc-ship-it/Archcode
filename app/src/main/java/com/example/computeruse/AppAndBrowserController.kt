package com.example.computeruse

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class AppAndBrowserController(
    private val context: Context,
    private val port: Int = 8082
) {
    private val appContext = context.applicationContext
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun getDeviceInfo(): String {
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val netCaps = cm.getNetworkCapabilities(cm.activeNetwork)
        val network = when {
            netCaps == null -> "Offline"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeMb = stat.availableBytes / (1024 * 1024)
        val totalMb = stat.totalBytes / (1024 * 1024)

        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().apply { am.getMemoryInfo(this) }
        val availRamMb = memInfo.availMem / (1024 * 1024)
        val totalRamMb = memInfo.totalMem / (1024 * 1024)

        val dm = appContext.resources.displayMetrics
        val accState = AccessibilityController.refreshSystemPermissionState(appContext)
        val screenState = ScreenCaptureManager.state.value

        return JSONObject().apply {
            put("ok", true)
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android_version", Build.VERSION.RELEASE)
            put("sdk_int", Build.VERSION.SDK_INT)
            put("battery_percent", pct)
            put("charging", charging)
            put("network", network)
            put("storage_free_mb", freeMb)
            put("storage_total_mb", totalMb)
            put("ram_free_mb", availRamMb)
            put("ram_total_mb", totalRamMb)
            put("screen_width_px", dm.widthPixels)
            put("screen_height_px", dm.heightPixels)
            put("density_dpi", dm.densityDpi)
            put("accessibility_enabled", accState.isEnabledInSettings)
            put("accessibility_bound", accState.isServiceBound)
            put("active_window_package", accState.activePackage)
            put("screen_capture_active", screenState.isCaptureActive)
            put("localhost_url", "http://127.0.0.1:$port")
            put("local_time", SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date()))
        }.toString(2)
    }

    suspend fun listApps(filter: String = "", includeSystem: Boolean = true): String =
        withContext(Dispatchers.Default) {
            val pm = appContext.packageManager
            val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launchIntent, 0)
            }

            val needle = filter.trim().lowercase()
            val arr = JSONArray()
            resolved
                .map { info ->
                    val pkg = info.activityInfo.packageName
                    val label = info.loadLabel(pm)?.toString().orEmpty()
                    val isSys = (info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    Triple(label, pkg, isSys)
                }
                .distinctBy { it.second }
                .filter { (_, _, isSys) -> includeSystem || !isSys }
                .filter { (label, pkg, _) ->
                    needle.isBlank() || needle in label.lowercase() || needle in pkg.lowercase()
                }
                .sortedBy { it.first.lowercase() }
                .take(80)
                .forEach { (label, pkg, isSys) ->
                    arr.put(JSONObject().apply {
                        put("label", label)
                        put("package_name", pkg)
                        put("is_system", isSys)
                    })
                }

            JSONObject().apply {
                put("ok", true)
                put("count", arr.length())
                put("apps", arr)
            }.toString(2)
        }

    suspend fun launchApp(target: String): String = withContext(Dispatchers.Default) {
        val raw = target.trim()
        if (raw.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'app' or 'package_name' is required.").toString(2)
        }

        val pm = appContext.packageManager
        val directIntent = pm.getLaunchIntentForPackage(raw)
        if (directIntent != null) {
            directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(directIntent)
            val confirmed = waitForForegroundPackage(raw)
            return@withContext JSONObject().apply {
                put("ok", true)
                put("launched_package", raw)
                put("foreground_confirmed", confirmed)
            }.toString(2)
        }

        val needle = raw.lowercase()
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launchIntent, 0)
        }

        val match = resolved.firstOrNull {
            it.loadLabel(pm).toString().equals(raw, ignoreCase = true)
        } ?: resolved.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            val pkg = it.activityInfo.packageName.lowercase()
            needle in label || needle in pkg
        }

        if (match == null) {
            return@withContext JSONObject().apply {
                put("ok", false)
                put("error", "No launchable app found matching '$raw'. Call device.list_apps to inspect installed apps.")
            }.toString(2)
        }

        val pkg = match.activityInfo.packageName
        val label = match.loadLabel(pm).toString()
        val launch = pm.getLaunchIntentForPackage(pkg)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(pkg, match.activityInfo.name)
            }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(launch)
        val confirmed = waitForForegroundPackage(pkg)

        JSONObject().apply {
            put("ok", true)
            put("launched_label", label)
            put("launched_package", pkg)
            put("foreground_confirmed", confirmed)
        }.toString(2)
    }

    private suspend fun waitForForegroundPackage(expectedPkg: String, maxWaitMs: Long = 600L): Boolean {
        if (ArchCodeAccessibilityService.instance == null) return false
        var elapsed = 0L
        while (elapsed < maxWaitMs) {
            val active = ArchCodeAccessibilityService.runtimeState.value.activePackage
            if (active.equals(expectedPkg, ignoreCase = true)) return true
            delay(25)
            elapsed += 25
        }
        return ArchCodeAccessibilityService.runtimeState.value.activePackage.equals(expectedPkg, ignoreCase = true)
    }

    fun openUrl(rawUrl: String): String {
        val url = rawUrl.trim()
        if (url.isBlank()) {
            return JSONObject().put("ok", false).put("error", "'url' is required.").toString(2)
        }
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        if (scheme !in setOf("http", "https", "geo", "mailto", "tel")) {
            return JSONObject().put("ok", false).put("error", "Unsupported URL scheme '$scheme'.").toString(2)
        }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            JSONObject().apply {
                put("ok", true)
                put("opened_url", url)
            }.toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "Failed to open URL: ${it.message}").toString(2)
        }
    }

    suspend fun getPageContent(rawUrl: String): String = withContext(Dispatchers.IO) {
        var currentUrl = rawUrl.trim()
        runCatching {
            var hop = 0
            while (true) {
                val blockReason = validatePublicHttpUrl(currentUrl)
                if (blockReason != null) {
                    return@withContext JSONObject().put("ok", false).put("error", blockReason).toString(2)
                }
                val req = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "ArchCode-ComputerUse/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code in setOf(301, 302, 303, 307, 308)) {
                        val loc = resp.header("Location")?.trim().orEmpty()
                        if (loc.isBlank() || hop >= 3) {
                            return@withContext JSONObject().put("ok", false).put("error", "Too many or empty redirects.").toString(2)
                        }
                        currentUrl = URI(currentUrl).resolve(loc).toString()
                        hop++
                        return@use
                    }
                    val stream = resp.body?.byteStream()
                    val buf = java.io.ByteArrayOutputStream()
                    if (stream != null) {
                        val chunk = ByteArray(8192)
                        var total = 0
                        while (total < MAX_FETCH_BYTES) {
                            val read = stream.read(chunk, 0, minOf(chunk.size, MAX_FETCH_BYTES - total))
                            if (read <= 0) break
                            buf.write(chunk, 0, read)
                            total += read
                        }
                    }
                    val raw = buf.toString("UTF-8")
                    val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                        .find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val links = Regex("""href\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
                        .findAll(raw)
                        .map { it.groupValues[1] }
                        .distinct()
                        .take(15)
                        .toList()
                    val cleaned = if (resp.header("Content-Type").orEmpty().contains("html", ignoreCase = true)) {
                        raw.replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                            .replace(Regex("<[^>]+>"), " ")
                            .replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                    } else {
                        raw
                    }
                    return@withContext JSONObject().apply {
                        put("ok", resp.isSuccessful)
                        put("status", resp.code)
                        put("url", currentUrl)
                        if (title.isNotBlank()) put("title", title)
                        put("links", JSONArray(links))
                        put("content", cleaned.take(7000))
                    }.toString(2)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            JSONObject().put("ok", false).put("error", "Redirect loop terminated.").toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "Failed to fetch URL: ${it.message}").toString(2)
        }
    }

    suspend fun waitMs(ms: Long): String {
        val clamped = ms.coerceIn(10L, 15_000L)
        delay(clamped)
        return JSONObject().put("ok", true).put("waited_ms", clamped).toString(2)
    }

    companion object {
        private const val MAX_FETCH_BYTES = 512 * 1024

        internal fun isDisallowedIpAddress(ip: InetAddress): Boolean {
            if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress || ip.isMulticastAddress) {
                return true
            }
            val bytes = ip.address
            if (bytes.size == 16) {
                // Block IPv6 unique local addresses (fc00::/7)
                if ((bytes[0].toInt() and 0xFE) == 0xFC) return true
            }
            return false
        }

        internal fun validatePublicHttpUrl(rawUrl: String): String? {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
                ?: return "Invalid URL syntax."
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") {
                return "Only http:// and https:// URLs are allowed."
            }
            val host = uri.host?.lowercase()?.trim().orEmpty()
            if (host.isBlank()) return "URL must include a hostname."
            if (host == "localhost" || host.endsWith(".localhost") || host == "metadata.google.internal") {
                return "Fetching local or metadata addresses is blocked."
            }
            val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
                ?: return null
            if (resolved.any { isDisallowedIpAddress(it) }) {
                return "Fetching private, loopback, or link-local IP addresses is blocked."
            }
            return null
        }
    }
}
