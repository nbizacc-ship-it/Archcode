package com.example.computeruse

import android.content.Context
import android.content.Intent
import android.app.KeyguardManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.view.KeyEvent
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Manages honest Android screen/lock-state inspection, bounded PARTIAL_WAKE_LOCK continuity
 * for screen-off headless node work, audio/media controls, alarms/timers, and safe draft composers.
 *
 * Security note: Android strictly blocks UI touch/gesture injection over a secure lock screen
 * (PIN/pattern/biometric). This controller never attempts to bypass keyguard security; instead
 * it exposes exact lock state so the agent stays in headless mode or asks the user to unlock.
 */
object PhoneNodePowerController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var activeWakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var wakeLockExpiresAtMs: Long = 0L

    @Volatile
    private var releaseJob: Job? = null

    fun getScreenAndLockState(context: Context): String {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isInteractive = pm.isInteractive
        val isKeyguardLocked = km.isKeyguardLocked
        val isKeyguardSecure = km.isKeyguardSecure
        val isDeviceLocked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            km.isDeviceLocked
        } else {
            isKeyguardLocked
        }
        val isPowerSave = pm.isPowerSaveMode
        val held = activeWakeLock?.isHeld == true
        val remSec = if (held) ((wakeLockExpiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L) else 0L

        val uiAutomationAvailable = isInteractive && !isDeviceLocked && !isKeyguardLocked
        val headlessAvailable = true
        val note = when {
            isDeviceLocked && isKeyguardSecure ->
                "Screen is securely locked. Headless tasks (files, web, GitHub, MCP, notifications, terminal) can run, but UI taps/swipes/screen capture are blocked by Android until you unlock."
            !isInteractive ->
                "Screen is off. Bounded CPU WakeLock can keep headless tasks running; turn on/unlock screen for Accessibility UI gestures."
            isKeyguardLocked ->
                "Keyguard is currently showing. Swipe/unlock device before running Accessibility UI gestures."
            else ->
                "Screen is awake and unlocked. Full UI + headless automation available."
        }

        return JSONObject().apply {
            put("ok", true)
            put("screen_on", isInteractive)
            put("keyguard_locked", isKeyguardLocked)
            put("device_locked", isDeviceLocked)
            put("keyguard_secure", isKeyguardSecure)
            put("power_save_mode", isPowerSave)
            put("ui_automation_available", uiAutomationAvailable)
            put("headless_node_available", headlessAvailable)
            put("wakelock_held", held)
            put("wakelock_remaining_sec", remSec)
            put("note", note)
        }.toString(2)
    }

    fun acquireWakeLock(context: Context, durationSec: Int = 180): String {
        val clampedSec = durationSec.coerceIn(15, 900)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        releaseInternal()
        return runCatching {
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ArchCode:PhoneNodeWakeLock")
            wl.setReferenceCounted(false)
            wl.acquire(clampedSec * 1000L)
            activeWakeLock = wl
            wakeLockExpiresAtMs = System.currentTimeMillis() + clampedSec * 1000L
            releaseJob = scope.launch {
                delay(clampedSec * 1000L + 500L)
                releaseInternal()
            }
            JSONObject().apply {
                put("ok", true)
                put("mode", "PARTIAL_WAKE_LOCK")
                put("duration_sec", clampedSec)
                put("expires_at_ms", wakeLockExpiresAtMs)
                put("note", "CPU stays awake for screen-off headless work (web, files, MCP, terminal, notifications). Does not bypass Android lock screen for UI taps.")
            }.toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "Failed to acquire WakeLock: ${it.message}").toString(2)
        }
    }

    fun releaseWakeLock(): String {
        val wasHeld = activeWakeLock?.isHeld == true
        releaseInternal()
        return JSONObject().apply {
            put("ok", true)
            put("released", wasHeld)
        }.toString(2)
    }

    private fun releaseInternal() {
        releaseJob?.cancel()
        releaseJob = null
        runCatching {
            if (activeWakeLock?.isHeld == true) activeWakeLock?.release()
        }
        activeWakeLock = null
        wakeLockExpiresAtMs = 0L
    }

    fun getAudioState(context: Context): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun pct(stream: Int): Int {
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val cur = am.getStreamVolume(stream)
            return ((cur * 100f) / max).toInt()
        }
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        return JSONObject().apply {
            put("ok", true)
            put("music_active", am.isMusicActive)
            put("ringer_mode", ringer)
            put("media_volume_pct", pct(AudioManager.STREAM_MUSIC))
            put("ring_volume_pct", pct(AudioManager.STREAM_RING))
            put("alarm_volume_pct", pct(AudioManager.STREAM_ALARM))
            put("notification_volume_pct", pct(AudioManager.STREAM_NOTIFICATION))
        }.toString(2)
    }

    fun setVolume(context: Context, streamName: String, percent: Int): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (streamName.trim().lowercase()) {
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        val clampedPct = percent.coerceIn(0, 100)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val targetIndex = ((clampedPct / 100f) * max).toInt().coerceIn(0, max)
        return runCatching {
            am.setStreamVolume(stream, targetIndex, 0)
            JSONObject().apply {
                put("ok", true)
                put("stream", streamName.ifBlank { "media" })
                put("volume_index", targetIndex)
                put("max_index", max)
                put("volume_pct", ((targetIndex * 100f) / max).toInt())
            }.toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "Could not change volume (Do Not Disturb may restrict it): ${it.message}").toString(2)
        }
    }

    fun mediaControl(context: Context, action: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val norm = action.trim().lowercase()
        val keyCode = when (norm) {
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev", "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return JSONObject().put("ok", false).put("error", "Unsupported media action '$action'. Use play_pause, play, pause, next, previous, or stop.").toString(2)
        }
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return JSONObject().apply {
            put("ok", true)
            put("action", norm)
            put("music_active_before", am.isMusicActive)
        }.toString(2)
    }

    fun createAlarmOrTimer(
        context: Context,
        mode: String,
        hour: Int,
        minute: Int,
        durationSec: Int,
        label: String
    ): String {
        val norm = mode.trim().lowercase()
        return runCatching {
            val intent = if (norm == "timer") {
                Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, durationSec.coerceIn(5, 86_400))
                    if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                    putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                    if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            JSONObject().apply {
                put("ok", true)
                put("mode", if (norm == "timer") "timer" else "alarm")
                put("label", label)
                if (norm == "timer") put("duration_sec", durationSec.coerceIn(5, 86_400))
                else {
                    put("hour", hour.coerceIn(0, 23))
                    put("minute", minute.coerceIn(0, 59))
                }
            }.toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "No Clock app handled intent: ${it.message}").toString(2)
        }
    }

    fun composeDraft(
        context: Context,
        channel: String,
        recipient: String,
        subject: String,
        body: String
    ): String {
        val norm = channel.trim().lowercase()
        return runCatching {
            val intent = when (norm) {
                "email", "mailto" -> Intent(Intent.ACTION_SENDTO).apply {
                    data = "mailto:".toUri()
                    if (recipient.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(recipient))
                    if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                "sms", "text" -> Intent(Intent.ACTION_SENDTO).apply {
                    data = "smsto:$recipient".toUri()
                    putExtra("sms_body", body)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                else -> Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                }.let { Intent.createChooser(it, "Share Draft").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            }
            context.startActivity(intent)
            JSONObject().apply {
                put("ok", true)
                put("channel", norm.ifBlank { "share" })
                put("recipient", recipient)
                put("note", "Opened draft composer for user review; message was NOT sent automatically.")
            }.toString(2)
        }.getOrElse {
            JSONObject().put("ok", false).put("error", "Failed to open draft composer: ${it.message}").toString(2)
        }
    }
}
