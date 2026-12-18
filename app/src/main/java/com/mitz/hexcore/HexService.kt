package com.mitz.hexcore

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.OvershootInterpolator

/**
 * Serviço de acessibilidade que hospeda tudo: o botão flutuante, o menu e os avisos (HUD).
 * Vantagens: não precisa de "sobrepor a outros apps", não tem notificação fixa,
 * o sistema não mata, e libera print/bloquear/notificações pelo menu.
 */
class HexService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        @Volatile
        var instance: HexService? = null
            private set
        private val main = Handler(Looper.getMainLooper())

        fun hud(msg: String) {
            main.post { instance?.showHud(msg) }
        }

        fun closeMenuNow() {
            main.post { instance?.closeMenu(instant = true) }
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var actions: QuickActions
    private val dp by lazy { resources.displayMetrics.density }

    private var btn: FloatingHexButton? = null
    private val btnLp = WindowManager.LayoutParams()
    private var snapAnim: ValueAnimator? = null

    private var menu: HexMenuView? = null
    private val menuLp = WindowManager.LayoutParams()
    private var menuAttached = false
    private var afterClose: (() -> Unit)? = null

    private var hudView: HudView? = null
    private val hudHide = Runnable { hideHud() }

    // =====================================================================
    // Ciclo de vida
    // =====================================================================

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        actions = QuickActions(this).also { it.start() }
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this)
        if (Prefs.showButton(this)) addButton()
        showHud("HEX·CORE ONLINE")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this) } catch (_: Exception) {}
        if (::actions.isInitialized) actions.stop()
        removeMenu()
        removeButton()
        hideHud()
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        when {
            key == null -> {}
            key == "btn_x" || key == "btn_y" -> {}
            key == "btn_size" || key == "show_btn" -> {
                removeButton()
                if (Prefs.showButton(this) && !menuAttached) addButton()
            }
            key == "idle_alpha" -> btn?.let { it.idleAlpha = Prefs.idleAlpha(this); it.wake() }
            else -> {
                menu?.reloadFromPrefs()
                btn?.palette = Prefs.palette(this)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val s = screen()
        btn?.let {
            btnLp.x = if (btnLp.x > s.x / 2 - btnLp.width / 2) s.x - btnLp.width - edgeGap() else edgeGap()
            btnLp.y = btnLp.y.coerceIn(0, (s.y - btnLp.height).coerceAtLeast(0))
            safeUpdate(it, btnLp)
        }
        if (menuAttached) {
            menuLp.width = s.x; menuLp.height = s.y
            menu?.let { safeUpdate(it, menuLp) }
        }
    }

    // =====================================================================
    // Botão flutuante
    // =====================================================================

    private fun edgeGap() = (3 * dp).toInt()

    private fun addButton() {
        if (btn != null) return
        val size = (Prefs.buttonSizeDp(this) * dp).toInt()
        val s = screen()
        val sp = Prefs.sp(this)
        btnLp.apply {
            width = size
            height = size
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            gravity = Gravity.TOP or Gravity.START
            x = sp.getInt("btn_x", s.x - size - edgeGap()).coerceIn(0, (s.x - size).coerceAtLeast(0))
            y = sp.getInt("btn_y", s.y / 3).coerceIn(0, (s.y - size).coerceAtLeast(0))
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val v = FloatingHexButton(this, size).apply {
            palette = Prefs.palette(this@HexService)
            idleAlpha = Prefs.idleAlpha(this@HexService)
            listener = object : FloatingHexButton.Listener {
                override fun onTap() = openMenu()
                override fun onLongPress() {
                    actions.launch(Intent(this@HexService, MainActivity::class.java))
                }
                override fun onDrag(x: Int, y: Int) {
                    snapAnim?.cancel()
                    btnLp.x = x; btnLp.y = y
                    safeUpdate(this@apply, btnLp)
                }
                override fun onDragEnd() = snapToEdge()
                override fun currentPos() = btnLp.x to btnLp.y
            }
        }
        try {
            wm.addView(v, btnLp)
            btn = v
            v.wake()
        } catch (_: Exception) {}
    }

    private fun removeButton() {
        snapAnim?.cancel()
        btn?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        btn = null
    }

    private fun snapToEdge() {
        val v = btn ?: return
        val s = screen()
        val size = btnLp.width
        val target = if (btnLp.x + size / 2 < s.x / 2) edgeGap() else s.x - size - edgeGap()
        btnLp.y = btnLp.y.coerceIn((24 * dp).toInt(), (s.y - size - 24 * dp).toInt().coerceAtLeast(0))
        snapAnim?.cancel()
        snapAnim = ValueAnimator.ofInt(btnLp.x, target).apply {
            duration = 280
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                btnLp.x = it.animatedValue as Int
                safeUpdate(v, btnLp)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    Prefs.sp(this@HexService).edit().putInt("btn_x", btnLp.x).putInt("btn_y", btnLp.y).apply()
                }
            })
            start()
        }
    }

    // =====================================================================
    // Menu hexagonal
    // =====================================================================

    private val menuListener = object : HexMenuView.Listener {
        override fun onSlotTap(index: Int, slot: Slot) = handleSlot(index, slot)
        override fun onSlotLongPress(index: Int, slot: Slot) = closeMenu { openEditor(index) }
        override fun onCenterTap() = closeMenu()
        override fun onCenterLongPress() = closeMenu { openEditor(-1) }
        override fun onDismissRequest() = closeMenu()
        override fun onNotifTap(item: NotifStore.Item) = closeMenu { openNotification(item) }
        override fun onNotifLongPress(item: NotifStore.Item) {
            HexNotifService.dismiss(item.key)
            showHud("NOTIFICAÇÃO DESCARTADA")
        }
        override fun onNotifPanelTap() = closeMenu {
            if (!NotifStore.connected) actions.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            else openEditor(-1)
        }
        override fun onClosed() {
            removeMenu()
            btn?.showAfterMenu()
            val f = afterClose
            afterClose = null
            f?.invoke()
        }
    }

    fun openMenu() {
        if (menuAttached) return
        val m = menu ?: HexMenuView(this).also {
            it.data = actions
            it.listener = menuListener
            menu = it
        }
        val s = screen()
        menuLp.apply {
            width = s.x
            height = s.y
            x = 0; y = 0
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            wm.addView(m, menuLp)
            menuAttached = true
        } catch (_: Exception) {
            return
        }
        actions.refresh()
        btn?.hideForMenu()
        val ox = btnLp.x + btnLp.width / 2f
        val oy = btnLp.y + btnLp.height / 2f
        m.open(if (btn != null) ox else s.x / 2f, if (btn != null) oy else s.y / 2f)
    }

    fun closeMenu(instant: Boolean = false, then: (() -> Unit)? = null) {
        if (!menuAttached) { then?.invoke(); return }
        if (then != null) afterClose = then
        menu?.close(instant)
    }

    private fun removeMenu() {
        if (!menuAttached) return
        menu?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        menuAttached = false
    }

    private fun handleSlot(index: Int, slot: Slot) {
        when (slot.type) {
            'A' -> slot.action?.let { runAction(it) }
            'P' -> closeMenu { if (!actions.launchApp(slot.value)) showHud("APP NÃO ENCONTRADO") }
            'I' -> when (slot.info) {
                Info.STORAGE -> closeMenu { actions.launch(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                Info.BATTERY -> closeMenu { actions.launch(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
                Info.RAM -> showHud(String.format("RAM %.1f / %.1f GB", actions.ramUsedGb, actions.ramTotalGb))
                null -> {}
            }
            else -> closeMenu { openEditor(index) }
        }
    }

    private fun runAction(a: Action) {
        when (a) {
            Action.SCREENSHOT -> closeMenu(instant = true) { takeScreenshot() }
            Action.LOCK -> closeMenu { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
            Action.NOTIFS -> closeMenu { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }
            Action.RECENTS -> closeMenu { performGlobalAction(GLOBAL_ACTION_RECENTS) }
            Action.FLASHLIGHT -> { actions.run(a); actions.refresh() }
            Action.RECORDER -> {
                if (!RecorderService.isRecording && !granted(Manifest.permission.RECORD_AUDIO)) {
                    closeMenu { needPermission("MICROFONE") }
                } else {
                    actions.run(a)
                    if (!RecorderService.isRecording) showHud("REC ● INICIANDO")
                }
            }
            Action.PHOTO -> {
                if (!granted(Manifest.permission.CAMERA)) closeMenu { needPermission("CÂMERA") }
                else closeMenu { actions.run(a) }
            }
            else -> closeMenu { actions.run(a) }
        }
    }

    /** Abre a notificação como se tivesse tocado nela na barra (cai no app se não der). */
    private fun openNotification(item: NotifStore.Item) {
        var ok = false
        val pi = item.intent
        if (pi != null) {
            try {
                val opts = if (Build.VERSION.SDK_INT >= 34) {
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle()
                } else null
                pi.send(this, 0, null, null, null, null, opts)
                ok = true
            } catch (_: Exception) {}
        }
        if (!ok && !actions.launchApp(item.pkg)) showHud("NÃO DEU PRA ABRIR")
        if (item.autoCancel) HexNotifService.dismiss(item.key)
    }

    private fun takeScreenshot() {
        btn?.hideInstant()
        main.postDelayed({
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            main.postDelayed({ btn?.showAfterMenu() }, 900)
        }, 280)
    }

    private fun needPermission(what: String) {
        showHud("PERMISSÃO NECESSÁRIA: $what")
        actions.launch(Intent(this, MainActivity::class.java))
    }

    private fun openEditor(slot: Int) {
        actions.launch(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_EDIT_SLOT, slot))
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    // =====================================================================
    // HUD (aviso estilo terminal no topo da tela)
    // =====================================================================

    fun showHud(msg: String) {
        if (!::wm.isInitialized) return
        val v = hudView ?: HudView(this).also { hv ->
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (54 * dp).toInt()
            }
            try { wm.addView(hv, lp) } catch (_: Exception) { return }
            hudView = hv
        }
        v.palette = Prefs.palette(this)
        v.setText(msg)
        v.alpha = 0f
        v.translationY = -12 * dp
        v.animate().alpha(1f).translationY(0f).setDuration(180).start()
        main.removeCallbacks(hudHide)
        main.postDelayed(hudHide, 1900)
    }

    private fun hideHud() {
        main.removeCallbacks(hudHide)
        val v = hudView ?: return
        hudView = null
        v.animate().alpha(0f).setDuration(200).withEndAction {
            try { wm.removeView(v) } catch (_: Exception) {}
        }.start()
    }

    // =====================================================================
    // Utilitários
    // =====================================================================

    private fun safeUpdate(v: View, lp: WindowManager.LayoutParams) {
        try { if (v.isAttachedToWindow) wm.updateViewLayout(v, lp) } catch (_: Exception) {}
    }

    private fun screen(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            p.set(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
        }
        return p
    }
}

/** Plaquinha de aviso com cantos cortados. */
@SuppressLint("ViewConstructor")
class HudView(context: Context) : View(context) {
    var palette = Palette(Prefs.PRESETS[0].primary, Prefs.PRESETS[0].secondary)
    private val dp = resources.displayMetrics.density
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.sharetech_mono)
        textSize = 13 * resources.displayMetrics.scaledDensity
        letterSpacing = 0.08f
    }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private var text = ""

    fun setText(t: String) {
        text = "▸ $t"
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (pText.measureText(text) + 36 * dp).toInt()
        val h = (36 * dp).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cut = 9 * dp
        path.reset()
        path.moveTo(cut, 0f); path.lineTo(w, 0f); path.lineTo(w, h - cut)
        path.lineTo(w - cut, h); path.lineTo(0f, h); path.lineTo(0f, cut); path.close()
        pFill.color = Color.argb(230, 4, 6, 10)
        c.drawPath(path, pFill)
        pStroke.strokeWidth = 1.4f * dp
        pStroke.color = palette.primary
        c.drawPath(path, pStroke)
        pFill.color = palette.secondary
        c.drawRect(0f, h - 3 * dp, 26 * dp, h, pFill)
        pText.color = palette.text
        c.drawText(text, 18 * dp, h / 2f + pText.textSize / 3f, pText)
    }
}
