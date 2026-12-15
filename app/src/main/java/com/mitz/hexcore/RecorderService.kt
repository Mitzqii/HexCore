package com.mitz.hexcore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Gravador de som em serviço de primeiro plano (o Android exige notificação enquanto grava). */
class RecorderService : Service() {

    companion object {
        @Volatile var isRecording = false
            private set
        @Volatile var startedAt = 0L
            private set
        private const val ACTION_STOP = "com.mitz.hexcore.STOP_REC"
        private const val CHANNEL = "hex_rec"
        private const val NOTIF_ID = 77

        fun stop(c: Context) {
            try {
                c.startService(Intent(c, RecorderService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {}
        }
    }

    private var rec: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRec(save = true)
            return START_NOT_STICKY
        }
        if (!isRecording) startRec()
        return START_NOT_STICKY
    }

    private fun startRec() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Gravador", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("REC ● HEX·CORE")
            .setContentText("Gravando áudio…")
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_launcher_mono), "PARAR", stopPi).build())
            .build()
        try {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            HexService.hud("SISTEMA BLOQUEOU O GRAVADOR")
            stopSelf(); return
        }

        try {
            val name = "REC_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".m4a"
            val dir = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/HexCore")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val u = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("insert")
            uri = u
            val fd = contentResolver.openFileDescriptor(u, "w") ?: throw IllegalStateException("fd")
            pfd = fd
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(fd.fileDescriptor)
            r.prepare()
            r.start()
            rec = r
            startedAt = SystemClock.elapsedRealtime()
            isRecording = true
            HexService.hud("REC ● GRAVANDO")
        } catch (e: Exception) {
            HexService.hud("FALHA NO GRAVADOR")
            stopRec(save = false)
        }
    }

    private fun stopRec(save: Boolean) {
        var ok = save
        rec?.let {
            try { it.stop() } catch (_: RuntimeException) { ok = false }  // gravação curta demais
            it.release()
        }
        rec = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        uri?.let { u ->
            try {
                if (ok) {
                    val cv = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    contentResolver.update(u, cv, null, null)
                } else {
                    contentResolver.delete(u, null, null)
                }
            } catch (_: Exception) {}
        }
        if (isRecording) {
            val dir = if (Build.VERSION.SDK_INT >= 31) "Recordings" else "Music"
            HexService.hud(if (ok) "ÁUDIO SALVO ▸ $dir/HexCore" else "GRAVAÇÃO DESCARTADA")
        }
        uri = null
        isRecording = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (isRecording) stopRec(save = true)
        super.onDestroy()
    }
}
