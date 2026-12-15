package com.mitz.hexcore

import android.Manifest
import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings

/**
 * Lê o estado do aparelho (1x por segundo, só com o menu aberto) e executa as ações rápidas.
 * O que o Android deixa alternar direto, alterna. O que ele bloqueia pra apps comuns
 * (Wi-Fi, avião, roteador, Bluetooth no 13+), abre o painel do sistema no ponto certo.
 */
class QuickActions(private val ctx: Context) {

    private val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
    private val bt: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val cam = ctx.getSystemService(CameraManager::class.java)
    private val am = ctx.getSystemService(ActivityManager::class.java)
    private val battery = ctx.getSystemService(BatteryManager::class.java)
    private val memInfo = ActivityManager.MemoryInfo()
    private val main = Handler(Looper.getMainLooper())

    /** Estado por Action.ordinal: true/false, ou null quando não se aplica / não dá pra saber. */
    val state = arrayOfNulls<Boolean>(Action.entries.size)
    var ramPct = 0
        private set
    var ramUsedGb = 0f
        private set
    var ramTotalGb = 0f
        private set
    var storagePct = 0
        private set
    var batteryPct = 0
        private set
    var charging = false
        private set

    private var lastStorageRead = 0L
    private var torchId: String? = null
    var torchOn = false
        private set

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) torchOn = enabled
        }
    }

    fun start() {
        torchId = findTorchCamera()
        try { cam?.registerTorchCallback(torchCb, main) } catch (_: Exception) {}
    }

    fun stop() {
        try { cam?.unregisterTorchCallback(torchCb) } catch (_: Exception) {}
    }

    fun refresh() {
        state[Action.WIFI.ordinal] = try { wifi?.isWifiEnabled } catch (_: Exception) { null }
        state[Action.BLUETOOTH.ordinal] = try { bt?.isEnabled } catch (_: Exception) { null }
        state[Action.AIRPLANE.ordinal] =
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        state[Action.HOTSPOT.ordinal] = hotspotOn()
        state[Action.FLASHLIGHT.ordinal] = torchOn
        state[Action.RECORDER.ordinal] = RecorderService.isRecording

        try {
            am?.getMemoryInfo(memInfo)
            val total = memInfo.totalMem.toFloat()
            val used = total - memInfo.availMem
            ramPct = ((used / total) * 100).toInt().coerceIn(0, 100)
            ramUsedGb = used / GB
            ramTotalGb = total / GB
        } catch (_: Exception) {}

        batteryPct = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 0
        charging = battery?.isCharging ?: false

        val now = SystemClock.uptimeMillis()
        if (now - lastStorageRead > 10_000 || lastStorageRead == 0L) {
            lastStorageRead = now
            try {
                val st = StatFs(Environment.getDataDirectory().path)
                val total = st.blockCountLong.toDouble() * st.blockSizeLong
                val free = st.availableBlocksLong.toDouble() * st.blockSizeLong
                storagePct = (((total - free) / total) * 100).toInt().coerceIn(0, 100)
            } catch (_: Exception) {}
        }
    }

    /** Executa ações que não dependem do serviço de acessibilidade. Retorna true = manter o menu aberto. */
    fun run(a: Action): Boolean = when (a) {
        Action.WIFI -> { launch(Intent(Settings.Panel.ACTION_WIFI)); false }
        Action.BLUETOOTH -> toggleBluetooth()
        Action.AIRPLANE -> { launch(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)); false }
        Action.HOTSPOT -> { openHotspot(); false }
        Action.FLASHLIGHT -> { toggleTorch(); true }
        Action.PHOTO -> { launch(GhostActivity.intent(ctx, GhostActivity.MODE_PHOTO)); false }
        Action.RECORDER -> {
            if (RecorderService.isRecording) RecorderService.stop(ctx)
            else launch(GhostActivity.intent(ctx, GhostActivity.MODE_REC))
            true
        }
        Action.SETTINGS -> {
            launch(Intent(ctx, MainActivity::class.java)); false
        }
        else -> false
    }

    fun launchApp(pkg: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return launch(i)
    }

    fun launch(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    private fun toggleTorch() {
        val id = torchId ?: findTorchCamera().also { torchId = it } ?: run {
            HexService.hud("SEM LANTERNA NESTE APARELHO"); return
        }
        try {
            cam?.setTorchMode(id, !torchOn)
            torchOn = !torchOn
            state[Action.FLASHLIGHT.ordinal] = torchOn
        } catch (_: Exception) {
            HexService.hud("LANTERNA OCUPADA (CÂMERA EM USO)")
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun toggleBluetooth(): Boolean {
        val ad = bt ?: run { HexService.hud("SEM BLUETOOTH"); return false }
        val hasConnect = Build.VERSION.SDK_INT < 31 ||
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        // Android 10 a 12: dá pra alternar direto, sem abrir nada.
        if (Build.VERSION.SDK_INT < 33 && hasConnect) {
            try {
                val ok = if (ad.isEnabled) ad.disable() else ad.enable()
                if (ok) {
                    HexService.hud(if (ad.isEnabled) "BLUETOOTH ▸ DESLIGANDO" else "BLUETOOTH ▸ LIGANDO")
                    return true
                }
            } catch (_: SecurityException) {}
        }
        // Android 13+: o sistema só permite pedir pra ligar (diálogo) ou abrir a tela.
        val opened = if (!ad.isEnabled && hasConnect) launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) else false
        if (!opened) launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        return false
    }

    private fun openHotspot() {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$TetherSettingsActivity")),
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
            Intent(Settings.ACTION_WIRELESS_SETTINGS)
        )
        for (i in candidates) if (launch(i)) return
    }

    private fun hotspotOn(): Boolean? = try {
        val m = WifiManager::class.java.getDeclaredMethod("isWifiApEnabled")
        m.isAccessible = true
        m.invoke(wifi) as? Boolean
    } catch (_: Throwable) {
        null
    }

    private fun findTorchCamera(): String? {
        val cm = cam ?: return null
        return try {
            val ids = cm.cameraIdList
            ids.firstOrNull { id ->
                val c = cm.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val GB = 1024f * 1024f * 1024f
    }
}
