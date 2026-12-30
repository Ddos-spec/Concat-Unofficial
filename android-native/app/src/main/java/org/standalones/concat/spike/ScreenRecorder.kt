package org.standalones.concat.spike

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the recording service and the editor tell each other. */
internal object ScreenRecording {
    var running by mutableStateOf(false)

    /** A finished recording the editor has not taken yet. */
    var finished by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)

    /** The screen's shape with its long side at most [limit], in the multiples of eight encoders want. */
    fun size(width: Int, height: Int, limit: Int): Pair<Int, Int> {
        val scale = min(1.0, limit.toDouble() / max(width, height).coerceAtLeast(1))
        fun eight(value: Int) = max(16, (value * scale / 8).roundToInt() * 8)
        return eight(width) to eight(height)
    }

    fun start(context: Context, resultCode: Int, data: Intent, sound: Boolean) {
        val intent = Intent(context, ScreenRecordService::class.java)
            .setAction(ScreenRecordService.ACTION_START)
            .putExtra(ScreenRecordService.CODE, resultCode)
            .putExtra(ScreenRecordService.DATA, data)
            .putExtra(ScreenRecordService.SOUND, sound)
        context.startForegroundService(intent)
    }

    fun stop(context: Context) {
        context.startService(Intent(context, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP))
    }
}

/**
 * Records the screen while the person uses the phone. Android only lets a foreground service of
 * the media projection kind do that, after the person agrees to it, once for each recording.
 */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var file: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            finish()
        } else if (recorder == null) {
            try {
                begin(intent)
            } catch (_: Exception) {
                ScreenRecording.problem = "Layar tidak bisa direkam di perangkat ini."
                finish()
            }
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        val sound = intent.getBooleanExtra(SOUND, false) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // The service has to be in the foreground before the projection may be taken.
        if (Build.VERSION.SDK_INT >= 29) {
            var kind = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (sound && Build.VERSION.SDK_INT >= 30) kind = kind or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTE, notification(), kind)
        } else {
            startForeground(NOTE, notification())
        }
        @Suppress("DEPRECATION")
        val data = requireNotNull(intent.getParcelableExtra<Intent>(DATA))
        val held = requireNotNull(
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra(CODE, 0), data),
        )
        projection = held
        // Without a callback Android 14 refuses to mirror; it also says when the person ends it.
        held.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() = finish()
            },
            Handler(Looper.getMainLooper()),
        )
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        val folder = File(filesDir, "recordings").apply { mkdirs() }
        val output = File(folder, "${System.currentTimeMillis()}_Layar.mp4")
        file = output
        // Not every encoder takes a tall 1080p picture, so a smaller one is tried after it.
        var size = ScreenRecording.size(metrics.widthPixels, metrics.heightPixels, 1920)
        val started = runCatching { started(output, size, sound) }.getOrElse {
            size = ScreenRecording.size(metrics.widthPixels, metrics.heightPixels, 1280)
            started(output, size, sound)
        }
        recorder = started
        display = held.createVirtualDisplay(
            "CipCit", size.first, size.second, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, started.surface, null, null,
        )
        ScreenRecording.running = true
    }

    private fun started(output: File, size: Pair<Int, Int>, sound: Boolean): MediaRecorder {
        @Suppress("DEPRECATION")
        val made = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        try {
            if (sound) made.setAudioSource(MediaRecorder.AudioSource.MIC)
            made.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            made.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (sound) {
                made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                made.setAudioSamplingRate(44_100)
                made.setAudioEncodingBitRate(128_000)
            }
            made.setVideoSize(size.first, size.second)
            made.setVideoFrameRate(30)
            made.setVideoEncodingBitRate(8_000_000)
            made.setOutputFile(output.absolutePath)
            made.prepare()
            made.start()
        } catch (error: Exception) {
            made.release()
            throw error
        }
        return made
    }

    /** Ends the recording and hands the file over; safe to reach twice. */
    private fun finish() {
        val recording = recorder
        val written = file
        recorder = null
        file = null
        if (recording != null) {
            // Stopping throws when not a single frame was written.
            val kept = runCatching { recording.stop() }.isSuccess && written != null && written.length() > 0
            recording.release()
            if (kept) {
                ScreenRecording.finished = written?.absolutePath
            } else {
                written?.delete()
                ScreenRecording.problem = "Rekaman layar terlalu singkat."
            }
        } else {
            written?.delete()
        }
        display?.release()
        display = null
        val held = projection
        projection = null
        held?.stop()
        ScreenRecording.running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) finish()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Rekam layar", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("CipCit merekam layar")
            .setContentText("Ketuk Berhenti setelah selesai.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, "Berhenti", stop).build())
            .build()
    }

    companion object {
        const val ACTION_START = "app.cipcit.editor.record.START"
        const val ACTION_STOP = "app.cipcit.editor.record.STOP"
        const val CODE = "code"
        const val DATA = "data"
        const val SOUND = "sound"
        private const val CHANNEL = "screen-recording"
        private const val NOTE = 41
    }
}

/**
 * The editor's side of screen recording: asks what to record and whether it may, and passes each
 * finished file to [onFile]. The returned action starts a recording, or stops the running one.
 */
@Composable
internal fun rememberScreenRecorder(onFile: (String) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    var asking by rememberSaveable { mutableStateOf(false) }
    var sound by rememberSaveable { mutableStateOf(false) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            runCatching { ScreenRecording.start(context, result.resultCode, data, sound) }
                .onFailure { ScreenRecording.problem = "Layar tidak bisa direkam di perangkat ini." }
        }
    }
    fun capture() {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        // The whole screen, so that switching to another app keeps being recorded.
        val request = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        runCatching { consent.launch(request) }
            .onFailure { ScreenRecording.problem = "Layar tidak bisa direkam di perangkat ini." }
    }
    // The microphone and the notification with its stop button each need a yes of their own;
    // recording goes on without either.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { capture() }
    fun ask(withSound: Boolean) {
        asking = false
        sound = withSound
        val wanted = buildList {
            if (withSound) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) capture() else permissions.launch(wanted.toTypedArray())
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Rekam layar") },
            text = { Text("Pakai aplikasi lain seperti biasa, lalu berhenti dari notifikasi atau dari CipCit.") },
            confirmButton = { TextButton(onClick = { ask(true) }) { Text("Dengan mikrofon") } },
            dismissButton = { TextButton(onClick = { ask(false) }) { Text("Tanpa suara") } },
        )
    }
    LaunchedEffect(ScreenRecording.finished) {
        val path = ScreenRecording.finished ?: return@LaunchedEffect
        ScreenRecording.finished = null
        onFile(path)
    }
    LaunchedEffect(ScreenRecording.problem) {
        val message = ScreenRecording.problem ?: return@LaunchedEffect
        ScreenRecording.problem = null
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    return { if (ScreenRecording.running) ScreenRecording.stop(context) else asking = true }
}
