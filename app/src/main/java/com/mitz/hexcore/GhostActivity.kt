package com.mitz.hexcore

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Activity 100% transparente e sem interface. Existe só porque o Android exige que
 * câmera/microfone sejam iniciados com o app "em primeiro plano". Ela abre, faz o serviço, some.
 *
 * Foto: Camera2 direto num ImageReader (sem preview na tela), espera a exposição/foco
 * estabilizarem por alguns frames e dispara. Salva em Pictures/HexCore.
 */
class GhostActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_PHOTO = 1
        const val MODE_REC = 2

        fun intent(c: Context, mode: Int): Intent =
            Intent(c, GhostActivity::class.java)
                .putExtra(EXTRA_MODE, mode)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

    private var started = false
    private var finished = false

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var jpegReader: ImageReader? = null
    private var yuvReader: ImageReader? = null
    private var orientListener: OrientationEventListener? = null
    @Volatile private var deviceOrientation = OrientationEventListener.ORIENTATION_UNKNOWN
    private var sensorOrientation = 90
    private var isFront = false
    private var afMode = CaptureRequest.CONTROL_AF_MODE_OFF
    private var frames = 0
    private var shot = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        if (started) return
        started = true
        when (intent.getIntExtra(EXTRA_MODE, 0)) {
            MODE_PHOTO -> startPhoto()
            MODE_REC -> startRec()
            else -> quit()
        }
    }

    override fun onDestroy() {
        releaseCamera()
        super.onDestroy()
    }

    private fun quit() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    // =====================================================================
    // Gravador: só dá a partida no serviço em primeiro plano e some
    // =====================================================================

    private fun startRec() {
        if (!has(Manifest.permission.RECORD_AUDIO)) {
            HexService.closeMenuNow()
            HexService.hud("PERMISSÃO NECESSÁRIA: MICROFONE")
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            startForegroundService(Intent(this, RecorderService::class.java))
        }
        quit()
    }

    // =====================================================================
    // Foto rápida
    // =====================================================================

    private fun startPhoto() {
        if (!has(Manifest.permission.CAMERA)) {
            HexService.hud("PERMISSÃO NECESSÁRIA: CÂMERA")
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            quit(); return
        }
        val cm = getSystemService(CameraManager::class.java) ?: return done("SEM CÂMERA")
        try {
            val wantFacing = if (Prefs.frontCamera(this)) CameraCharacteristics.LENS_FACING_FRONT
            else CameraCharacteristics.LENS_FACING_BACK
            val ids = cm.cameraIdList
            val id = ids.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wantFacing }
                ?: ids.firstOrNull() ?: return done("SEM CÂMERA")
            val ch = cm.getCameraCharacteristics(id)
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            isFront = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            val afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            afMode = when {
                afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) -> CaptureRequest.CONTROL_AF_MODE_AUTO
                else -> CaptureRequest.CONTROL_AF_MODE_OFF
            }
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return done("CÂMERA INCOMPATÍVEL")
            val jpegSizes = map.getOutputSizes(ImageFormat.JPEG) ?: return done("CÂMERA INCOMPATÍVEL")
            // até ~12 MP: qualidade boa sem travar aparelho mediano
            val jpeg = jpegSizes.filter { it.width.toLong() * it.height <= 12_600_000L }
                .maxByOrNull { it.width.toLong() * it.height } ?: jpegSizes.first()
            val ratio = jpeg.width.toFloat() / jpeg.height
            val yuv = (map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray<Size>())
                .filter { it.width <= 1280 && it.height <= 960 }
                .minByOrNull { abs(it.width.toFloat() / it.height - ratio) * 2000 + abs(it.width - 640) }
                ?: Size(640, 480)

            val t = HandlerThread("hex-shot").also { it.start() }
            thread = t
            val h = Handler(t.looper)
            handler = h

            jpegReader = ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2).apply {
                setOnImageAvailableListener({ r ->
                    val img = r.acquireNextImage() ?: return@setOnImageAvailableListener
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    save(bytes)
                }, h)
            }
            yuvReader = ImageReader.newInstance(yuv.width, yuv.height, ImageFormat.YUV_420_888, 3).apply {
                setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, h)
            }

            orientListener = object : OrientationEventListener(this) {
                override fun onOrientationChanged(o: Int) { deviceOrientation = o }
            }.also { if (it.canDetectOrientation()) it.enable() }

            h.postDelayed({ if (!finished) done("TEMPO ESGOTADO NA CÂMERA") }, 6000)
            cm.openCamera(id, stateCb, h)
        } catch (e: Exception) {
            done("CÂMERA OCUPADA")
        }
    }

    private val stateCb = object : CameraDevice.StateCallback() {
        override fun onOpened(d: CameraDevice) {
            device = d
            val h = handler ?: return
            val y = yuvReader ?: return
            val j = jpegReader ?: return
            val outs = listOf(OutputConfiguration(y.surface), OutputConfiguration(j.surface))
            val exec = Executor { h.post(it) }
            try {
                d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outs, exec, sessionCb))
            } catch (e: Exception) {
                done("FALHA NA SESSÃO")
            }
        }
        override fun onDisconnected(d: CameraDevice) { d.close(); device = null; done("CÂMERA DESCONECTADA") }
        override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; done("CÂMERA OCUPADA") }
    }

    private val sessionCb = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(s: CameraCaptureSession) {
            session = s
            val d = device ?: return
            try {
                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(yuvReader!!.surface)
                    set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.CONTROL_AF_MODE, afMode)
                }
                s.setRepeatingRequest(req.build(), previewCb, handler)
            } catch (e: Exception) {
                done("FALHA NO PREVIEW")
            }
        }
        override fun onConfigureFailed(s: CameraCaptureSession) = done("CÂMERA INCOMPATÍVEL")
    }

    private val previewCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            if (shot) return
            frames++
            val ae = result.get(CaptureResult.CONTROL_AE_STATE)
            val af = result.get(CaptureResult.CONTROL_AF_STATE)
            val aeOk = ae == null || ae == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED || ae == CaptureResult.CONTROL_AE_STATE_LOCKED
            val afOk = afMode == CaptureRequest.CONTROL_AF_MODE_OFF || af == null ||
                af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                af == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED || af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
            if ((frames >= 5 && aeOk && afOk) || frames >= 45) shoot()
        }
    }

    private fun shoot() {
        if (shot) return
        shot = true
        val d = device ?: return done("CÂMERA PERDIDA")
        val s = session ?: return done("CÂMERA PERDIDA")
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(jpegReader!!.surface)
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AF_MODE, afMode)
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                set(CaptureRequest.JPEG_QUALITY, 92.toByte())
            }
            s.capture(req.build(), null, handler)
        } catch (e: Exception) {
            done("FALHA AO CAPTURAR")
        }
    }

    private fun jpegOrientation(): Int {
        var o = deviceOrientation
        if (o == OrientationEventListener.ORIENTATION_UNKNOWN) {
            @Suppress("DEPRECATION")
            val rot = when (windowManager.defaultDisplay.rotation) {
                Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
            }
            o = (360 - rot) % 360
        }
        o = ((o + 45) / 90 * 90) % 360
        return if (isFront) (sensorOrientation - o + 360) % 360 else (sensorOrientation + o) % 360
    }

    private fun save(bytes: ByteArray) {
        try {
            val name = "HEX_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/HexCore")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                ?: return done("FALHA AO SALVAR")
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            cv.clear()
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
            buzz()
            done("FOTO SALVA ▸ Pictures/HexCore")
        } catch (e: Exception) {
            done("FALHA AO SALVAR")
        }
    }

    private fun buzz() {
        try {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(35, 180))
        } catch (_: Exception) {}
    }

    /** Termina tudo (uma vez só), solta a câmera e some. */
    private fun done(msg: String) {
        if (finished) return
        finished = true
        HexService.hud(msg)
        runOnUiThread {
            releaseCamera()
            quit()
        }
    }

    private fun releaseCamera() {
        orientListener?.disable(); orientListener = null
        val h = handler
        val s = session; val d = device; val j = jpegReader; val y = yuvReader
        session = null; device = null; jpegReader = null; yuvReader = null; handler = null
        val t = thread; thread = null
        val release = Runnable {
            try { s?.close() } catch (_: Exception) {}
            try { d?.close() } catch (_: Exception) {}
            try { j?.close() } catch (_: Exception) {}
            try { y?.close() } catch (_: Exception) {}
            t?.quitSafely()
        }
        if (h != null) h.post(release) else release.run()
    }
}
