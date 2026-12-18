package com.mitz.hexcore

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        const val EXTRA_EDIT_SLOT = "edit_slot"
    }

    private val dp by lazy { resources.displayMetrics.density }
    private val fBold: Typeface by lazy { resources.getFont(R.font.orbitron_bold) }
    private val fBlack: Typeface by lazy { resources.getFont(R.font.orbitron_black) }
    private val fMono: Typeface by lazy { resources.getFont(R.font.sharetech_mono) }

    private lateinit var pal: Palette
    private lateinit var scroll: ScrollView
    private var preview: HexMenuView? = null
    private var previewData: QuickActions? = null
    private val statusViews = mutableListOf<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewData = QuickActions(this)
        buildUi()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun handleIntent(i: Intent?) {
        val slot = i?.getIntExtra(EXTRA_EDIT_SLOT, -2) ?: -2
        if (slot >= 0) {
            i?.removeExtra(EXTRA_EDIT_SLOT)
            scroll.post { editSlot(slot) }
        }
    }

    // =====================================================================
    // Interface
    // =====================================================================

    private fun buildUi() {
        val keepScroll = if (::scroll.isInitialized) scroll.scrollY else 0
        pal = Prefs.palette(this)
        statusViews.clear()
        window.statusBarColor = Color.rgb(5, 7, 10)

        scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(5, 7, 10)); isFillViewport = true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (32 * dp).toInt())
        }
        scroll.addView(col)

        // ---- cabeçalho ----
        col.addView(text("HEX·CORE", 30f, pal.primary, fBlack).apply { letterSpacing = 0.08f })
        col.addView(text("// MENU HEXAGONAL FLUTUANTE  ▸  v1.0", 11f, pal.text, fMono).apply { alpha = 0.75f })
        col.addView(divider())

        // ---- status ----
        col.addView(section("01 // SISTEMA"))
        col.addView(statusRow(
            "SERVIÇO DO BOTÃO",
            { a11yEnabled() },
            "ATIVAR"
        ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        col.addView(statusRow(
            "CÂMERA · MICROFONE · NOTIF.",
            { missingPerms().isEmpty() },
            "CONCEDER"
        ) { requestPermissions(missingPerms().toTypedArray(), 7) })
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(text(
                "Se o HEX·CORE aparecer bloqueado (cinza) na Acessibilidade: Info do app ▸ ⋮ ▸ \"Permitir configurações restritas\" e tente de novo.",
                11f, pal.text, fMono
            ).apply { alpha = 0.7f; setPadding(0, (4 * dp).toInt(), 0, (6 * dp).toInt()) })
            col.addView(button("ABRIR INFO DO APP", pal.secondary) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }
        col.addView(divider())

        // ---- editor ----
        col.addView(section("02 // HEXÁGONOS"))
        col.addView(text("Toque num hexágono pra trocar o que ele faz. Segure pra limpar. No menu de verdade: segure qualquer hex pra editar, segure o núcleo pra abrir esta tela.", 11f, pal.text, fMono).apply { alpha = 0.75f })
        val sw = resources.displayMetrics.widthPixels - (32 * dp).toInt()
        val pv = HexMenuView(this, editMode = true).apply {
            data = previewData
            listener = object : HexMenuView.Listener {
                override fun onSlotTap(index: Int, slot: Slot) = editSlot(index)
                override fun onSlotLongPress(index: Int, slot: Slot) {
                    Prefs.setSlot(this@MainActivity, index, Slot.EMPTY); refreshPreview()
                }
                override fun onCenterTap() = replay()
            }
        }
        preview = pv
        col.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (sw * 1.08f).toInt()).apply {
            topMargin = (8 * dp).toInt()
        })
        col.addView(button("RESTAURAR PADRÃO", pal.primary) {
            confirm("Restaurar os hexágonos padrão?") {
                val e = Prefs.sp(this).edit()
                for (i in 0 until Prefs.SLOT_COUNT) e.remove("slot_$i")
                e.apply(); refreshPreview()
            }
        })
        col.addView(divider())

        // ---- cores ----
        col.addView(section("03 // CORES"))
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (p in Prefs.PRESETS) presetRow.addView(presetChip(p))
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(presetRow) })
        col.addView(colorEditor("PRIMÁRIA", true))
        col.addView(colorEditor("SECUNDÁRIA", false))
        col.addView(divider())

        // ---- opções ----
        col.addView(section("04 // AJUSTES"))
        col.addView(switchRow("Mostrar botão flutuante", Prefs.showButton(this)) { Prefs.sp(this).edit().putBoolean("show_btn", it).apply() })
        col.addView(switchRow("Ícones de apps na cor do tema", Prefs.tintIcons(this)) {
            Prefs.sp(this).edit().putBoolean("tint_icons", it).apply(); refreshPreview()
        })
        col.addView(switchRow("Foto rápida com câmera frontal", Prefs.frontCamera(this)) { Prefs.sp(this).edit().putBoolean("front_cam", it).apply() })
        col.addView(sliderRow("Tamanho do botão", 40, 76, Prefs.buttonSizeDp(this), "dp") { Prefs.sp(this).edit().putInt("btn_size", it).apply() })
        col.addView(sliderRow("Opacidade parado", 15, 100, (Prefs.idleAlpha(this) * 100).toInt(), "%") { Prefs.sp(this).edit().putInt("idle_alpha", it).apply() })
        col.addView(divider())

        // ---- notificações ----
        col.addView(section("05 // NOTIFICAÇÕES"))
        col.addView(statusRow("ACESSO ÀS NOTIFICAÇÕES", { notifAccess() }, "ATIVAR") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        col.addView(switchRow("Painel de notificações no menu", Prefs.notifPanel(this)) {
            Prefs.sp(this).edit().putBoolean("notif_panel", it).apply()
        })
        val chosen = Prefs.notifPkgs(this).size
        col.addView(button(if (chosen == 0) "ESCOLHER APPS" else "ESCOLHER APPS  [$chosen]", pal.primary) { pickNotifApps() })
        col.addView(text("Toque numa notificação no menu pra abrir. Segure pra descartar.", 11f, pal.text, fMono).apply {
            alpha = 0.7f; setPadding(0, (6 * dp).toInt(), 0, 0)
        })
        col.addView(divider())

        col.addView(text("Mitz 7k", 22f, pal.secondary, fBlack).apply {
            gravity = Gravity.END
            setShadowLayer(10 * dp, 0f, 0f, pal.a(pal.secondary, 160))
        })

        setContentView(scroll)
        scroll.post { scroll.scrollTo(0, keepScroll) }
        refreshStatus()
    }

    private fun refreshPreview() {
        preview?.applyConfig(Prefs.slots(this), pal, Prefs.tintIcons(this))
    }

    private fun refreshStatus() = statusViews.forEach { it() }

    // ---- componentes ----

    private fun text(s: String, size: Float, color: Int, tf: Typeface) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); typeface = tf
    }

    private fun section(s: String) = text(s, 14f, pal.primary, fBold).apply {
        letterSpacing = 0.12f
        setPadding(0, (6 * dp).toInt(), 0, (8 * dp).toInt())
    }

    private fun divider() = View(this).apply {
        background = CutDrawable(pal.a(pal.primary, 90), 0, 0f, 1 * dp)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (2 * dp).toInt()).apply {
            topMargin = (18 * dp).toInt(); bottomMargin = (14 * dp).toInt()
        }
    }

    private fun button(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; typeface = fBold; textSize = 12f; letterSpacing = 0.1f
        setTextColor(color); gravity = Gravity.CENTER
        background = CutDrawable(color, pal.a(color, 30), 10 * dp, 1.4f * dp)
        setPadding((16 * dp).toInt(), (11 * dp).toInt(), (16 * dp).toInt(), (11 * dp).toInt())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (8 * dp).toInt()
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun statusRow(label: String, ok: () -> Boolean, action: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(label, 12f, pal.text, fMono))
        val st = text("", 13f, pal.primary, fBold)
        info.addView(st)
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val b = button(action, pal.primary, onClick)
        row.addView(b)
        statusViews += {
            val good = ok()
            st.text = if (good) "● ONLINE" else "○ OFFLINE"
            st.setTextColor(if (good) pal.primary else pal.secondary)
            b.visibility = if (good) View.GONE else View.VISIBLE
        }
        return row
    }

    private fun presetChip(p: Preset) = TextView(this).apply {
        text = p.name; typeface = fBold; textSize = 10f; letterSpacing = 0.08f
        setTextColor(p.primary); gravity = Gravity.CENTER
        val selected = p.primary == pal.primary && p.secondary == pal.secondary
        background = CutDrawable(p.primary, if (selected) pal.a(p.primary, 70) else pal.a(p.secondary, 25), 8 * dp, 1.4f * dp)
        setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (8 * dp).toInt()
        }
        setOnClickListener { Prefs.setColors(this@MainActivity, p.primary, p.secondary); buildUi() }
    }

    private fun colorEditor(label: String, primary: Boolean): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        var current = if (primary) pal.primary else pal.secondary
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val swatch = View(this).apply { background = CutDrawable(Color.WHITE, current, 6 * dp, 1 * dp) }
        head.addView(swatch, LinearLayout.LayoutParams((34 * dp).toInt(), (26 * dp).toInt()).apply { rightMargin = (10 * dp).toInt() })
        head.addView(text(label, 12f, pal.text, fBold), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        var muting = false
        val hexField = EditText(this).apply {
            setText(String.format("#%06X", current and 0xFFFFFF))
            typeface = fMono; textSize = 14f; setTextColor(pal.text)
            filters = arrayOf(InputFilter.LengthFilter(7), InputFilter.AllCaps())
            backgroundTintList = ColorStateList.valueOf(pal.primary)
            setSingleLine()
        }
        head.addView(hexField, LinearLayout.LayoutParams((110 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(head)

        val hsv = FloatArray(3)
        Color.colorToHSV(current, hsv)
        val hue = SeekBar(this).apply {
            max = 360; progress = hsv[0].toInt()
            progressTintList = ColorStateList.valueOf(pal.primary)
            thumbTintList = ColorStateList.valueOf(pal.secondary)
        }
        box.addView(hue)

        fun live(c: Int) {
            current = c
            (swatch.background as CutDrawable).fill = c
            swatch.invalidate()
            val p = if (primary) Palette(c, pal.secondary) else Palette(pal.primary, c)
            preview?.applyConfig(Prefs.slots(this), p, Prefs.tintIcons(this))
        }
        fun commit() {
            if (primary) Prefs.setColors(this, current, pal.secondary) else Prefs.setColors(this, pal.primary, current)
            buildUi()
        }

        hue.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                if (!fromUser) return
                val h = FloatArray(3)
                Color.colorToHSV(current, h)
                h[0] = v.toFloat()
                if (h[1] < 0.25f) h[1] = 1f
                if (h[2] < 0.5f) h[2] = 1f
                val c = Color.HSVToColor(h)
                muting = true
                hexField.setText(String.format("#%06X", c and 0xFFFFFF))
                muting = false
                live(c)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) = commit()
        })
        hexField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (muting) return
                val str = s?.toString() ?: return
                if (str.length == 7 && str.startsWith("#")) {
                    try {
                        val c = Color.parseColor(str)
                        live(c)
                        commit()
                    } catch (_: IllegalArgumentException) {}
                }
            }
        })
        return box
    }

    private fun switchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label; typeface = fMono; textSize = 13f; setTextColor(pal.text)
        isChecked = value
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(pal.primary, Color.GRAY))
        trackTintList = ColorStateList(states, intArrayOf(pal.a(pal.primary, 120), Color.DKGRAY))
        setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        setOnCheckedChangeListener { _, b -> onChange(b) }
    }

    private fun sliderRow(label: String, min: Int, max: Int, value: Int, unit: String, onDone: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, (8 * dp).toInt(), 0, 0) }
        val t = text("$label: $value$unit", 13f, pal.text, fMono)
        box.addView(t)
        box.addView(SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            progressTintList = ColorStateList.valueOf(pal.primary)
            thumbTintList = ColorStateList.valueOf(pal.secondary)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) { t.text = "$label: ${v + min}$unit" }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) = onDone(sb.progress + min)
            })
        })
        return box
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage(msg)
            .setPositiveButton("SIM") { _, _ -> yes() }
            .setNegativeButton("NÃO", null)
            .show()
    }

    // =====================================================================
    // Edição de slots
    // =====================================================================

    private fun editSlot(i: Int) {
        if (i !in 0 until Prefs.SLOT_COUNT) return
        val ring = if (i < 6) "ANEL INTERNO" else "ANEL EXTERNO"
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("HEX ${i + 1} // $ring")
            .setItems(arrayOf("⚡  Ação rápida", "▣  Abrir um app", "◔  Info do sistema", "✕  Deixar vazio")) { _, w ->
                when (w) {
                    0 -> pickAction(i)
                    1 -> pickApp(i)
                    2 -> pickInfo(i)
                    else -> { Prefs.setSlot(this, i, Slot.EMPTY); refreshPreview() }
                }
            }
            .show()
    }

    private fun pickAction(i: Int) {
        val list = Action.entries
        val names = list.map { a ->
            a.label + when (a) {
                Action.WIFI, Action.AIRPLANE, Action.HOTSPOT -> "  (abre o painel do sistema)"
                Action.BLUETOOTH -> if (Build.VERSION.SDK_INT >= 33) "  (painel no Android 13+)" else "  (liga/desliga direto)"
                Action.PHOTO -> "  (foto sem abrir câmera)"
                else -> ""
            }
        }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("AÇÃO RÁPIDA")
            .setItems(names) { _, w -> Prefs.setSlot(this, i, Slot.act(list[w])); refreshPreview() }
            .show()
    }

    private fun pickInfo(i: Int) {
        val list = Info.entries
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("INFO DO SISTEMA")
            .setItems(list.map { it.label }.toTypedArray()) { _, w -> Prefs.setSlot(this, i, Slot.info(list[w])); refreshPreview() }
            .show()
    }

    private fun notifAccess(): Boolean = try {
        getSystemService(android.app.NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(this, HexNotifService::class.java)) == true
    } catch (_: Exception) {
        false
    }

    private fun loadApps(): List<AppEntry> {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName, ComponentName(it.activityInfo.packageName, it.activityInfo.name)) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    private fun pickNotifApps() {
        Thread {
            val sel = Prefs.notifPkgs(this).toMutableSet()
            // os já marcados aparecem primeiro
            val apps = loadApps().sortedBy { if (it.pkg in sel) 0 else 1 }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val checked = BooleanArray(apps.size) { apps[it].pkg in sel }
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("APPS NO PAINEL")
                    .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), checked) { _, w, on ->
                        if (on) sel += apps[w].pkg else sel -= apps[w].pkg
                    }
                    .setPositiveButton("SALVAR") { _, _ -> Prefs.setNotifPkgs(this, sel); buildUi() }
                    .setNegativeButton("CANCELAR", null)
                    .show()
            }
        }.start()
    }

    private data class AppEntry(val label: String, val pkg: String, val component: ComponentName)

    private fun pickApp(i: Int) {
        val pm = packageManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), 0)
        }
        val search = EditText(this).apply {
            hint = "buscar app…"; typeface = fMono; setSingleLine()
            backgroundTintList = ColorStateList.valueOf(pal.primary)
        }
        val listView = ListView(this)
        box.addView(search)
        box.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (420 * dp).toInt()))

        val all = mutableListOf<AppEntry>()
        var shown = listOf<AppEntry>()
        val iconCache = HashMap<String, Drawable>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(p: Int) = shown[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val row = (convert as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                    addView(ImageView(this@MainActivity), LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt()).apply { rightMargin = (12 * dp).toInt() })
                    addView(text("", 14f, Color.WHITE, fMono))
                }
                val e = shown[p]
                (row.getChildAt(0) as ImageView).setImageDrawable(
                    iconCache.getOrPut(e.pkg) { try { pm.getActivityIcon(e.component) } catch (_: Exception) { pm.defaultActivityIcon } }
                )
                (row.getChildAt(1) as TextView).text = e.label
                return row
            }
        }
        listView.adapter = adapter

        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("ESCOLHER APP")
            .setView(box)
            .setNegativeButton("CANCELAR", null)
            .show()

        listView.setOnItemClickListener { _, _, p, _ ->
            Prefs.setSlot(this, i, Slot.app(shown[p].pkg)); refreshPreview(); dlg.dismiss()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                shown = if (q.isEmpty()) all.toList() else all.filter { it.label.lowercase().contains(q) }
                adapter.notifyDataSetChanged()
            }
        })

        Thread {
            val res = loadApps()
            runOnUiThread {
                all.clear(); all.addAll(res)
                shown = all.toList()
                adapter.notifyDataSetChanged()
            }
        }.start()
    }

    // =====================================================================
    // Permissões / status
    // =====================================================================

    private fun a11yEnabled(): Boolean {
        if (HexService.instance != null) return true
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, HexService::class.java).flattenToString()
        return list.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun missingPerms(): List<String> {
        val want = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) want += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 31) want += Manifest.permission.BLUETOOTH_CONNECT
        return want.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
        if (missingPerms().isNotEmpty() && permissions.any { !shouldShowRequestPermissionRationale(it) && checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            // negado com "não perguntar de novo": manda pra tela do app
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
}

/** Fundo com cantos cortados (sup. esquerdo e inf. direito), estilo HUD. */
class CutDrawable(var stroke: Int, var fill: Int, private val cut: Float, private val sw: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val l = b.left + sw / 2; val t = b.top + sw / 2; val r = b.right - sw / 2; val bt = b.bottom - sw / 2
        path.reset()
        path.moveTo(l + cut, t); path.lineTo(r, t); path.lineTo(r, bt - cut)
        path.lineTo(r - cut, bt); path.lineTo(l, bt); path.lineTo(l, t + cut); path.close()
        if (Color.alpha(fill) > 0) {
            p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p)
        }
        if (sw > 0f) {
            p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = stroke; c.drawPath(path, p)
        }
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { p.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
