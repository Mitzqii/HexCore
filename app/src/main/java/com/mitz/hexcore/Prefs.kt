package com.mitz.hexcore

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

/** O que mora dentro de cada hexágono. */
data class Slot(val type: Char, val value: String) {
    val action: Action? get() = if (type == 'A') Action.from(value) else null
    val info: Info? get() = if (type == 'I') Info.from(value) else null
    val isEmpty get() = type == 'E'
    fun encode() = "$type:$value"

    companion object {
        val EMPTY = Slot('E', "")
        fun act(a: Action) = Slot('A', a.name)
        fun app(pkg: String) = Slot('P', pkg)
        fun info(i: Info) = Slot('I', i.name)
        fun decode(s: String?): Slot {
            if (s == null || s.length < 2 || s[1] != ':') return EMPTY
            return Slot(s[0], s.substring(2))
        }
    }
}

enum class Action(val label: String) {
    SCREENSHOT("PRINT"), WIFI("WI-FI"), BLUETOOTH("BLUETOOTH"), AIRPLANE("AVIÃO"),
    HOTSPOT("ROTEADOR"), FLASHLIGHT("LANTERNA"), PHOTO("FOTO"), RECORDER("GRAVADOR"),
    LOCK("BLOQUEAR"), NOTIFS("NOTIFIC."), RECENTS("RECENTES"), SETTINGS("CONFIG");

    companion object {
        fun from(s: String) = entries.firstOrNull { it.name == s }
    }
}

enum class Info(val label: String) {
    RAM("RAM"), STORAGE("ARMAZ."), BATTERY("BATERIA");

    companion object {
        fun from(s: String) = entries.firstOrNull { it.name == s }
    }
}

/** Paleta derivada de duas cores escolhidas pelo usuário. */
class Palette(val primary: Int, val secondary: Int) {
    fun a(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
    val text = Color.rgb(
        (Color.red(primary) + 255 * 2) / 3,
        (Color.green(primary) + 255 * 2) / 3,
        (Color.blue(primary) + 255 * 2) / 3
    )
}

data class Preset(val name: String, val primary: Int, val secondary: Int)

object Prefs {
    const val SLOT_COUNT = 18
    private const val FILE = "hexcore"

    val PRESETS = listOf(
        Preset("NERV", 0xFFFF8A00.toInt(), 0xFFFF2A2A.toInt()),
        Preset("NETRUNNER", 0xFF00F0FF.toInt(), 0xFFFF00A0.toInt()),
        Preset("SAMURAI", 0xFFFCEE0A.toInt(), 0xFF00F0FF.toInt()),
        Preset("ARASAKA", 0xFFFF1F3D.toInt(), 0xFFFFC400.toInt()),
        Preset("MILITECH", 0xFFB6FF00.toInt(), 0xFF00FFA2.toInt()),
        Preset("SYNTH", 0xFFC651FF.toInt(), 0xFF00E5FF.toInt()),
    )

    private val DEFAULT_SLOTS = arrayOf(
        // anel interno (6)
        Slot.act(Action.SCREENSHOT), Slot.act(Action.WIFI), Slot.act(Action.BLUETOOTH),
        Slot.act(Action.FLASHLIGHT), Slot.act(Action.PHOTO), Slot.act(Action.RECORDER),
        // anel externo (12)
        Slot.act(Action.AIRPLANE), Slot.EMPTY, Slot.act(Action.HOTSPOT), Slot.EMPTY,
        Slot.info(Info.RAM), Slot.EMPTY, Slot.act(Action.LOCK), Slot.EMPTY,
        Slot.info(Info.STORAGE), Slot.EMPTY, Slot.act(Action.SETTINGS), Slot.EMPTY,
    )

    fun sp(c: Context): SharedPreferences = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun slots(c: Context): Array<Slot> {
        val p = sp(c)
        return Array(SLOT_COUNT) { i ->
            val raw = p.getString("slot_$i", null)
            if (raw == null) DEFAULT_SLOTS[i] else Slot.decode(raw)
        }
    }

    fun setSlot(c: Context, i: Int, s: Slot) = sp(c).edit().putString("slot_$i", s.encode()).apply()

    fun palette(c: Context): Palette {
        val p = sp(c)
        return Palette(
            p.getInt("primary", PRESETS[0].primary),
            p.getInt("secondary", PRESETS[0].secondary)
        )
    }

    fun setColors(c: Context, primary: Int, secondary: Int) =
        sp(c).edit().putInt("primary", primary).putInt("secondary", secondary).apply()

    fun tintIcons(c: Context) = sp(c).getBoolean("tint_icons", true)
    fun frontCamera(c: Context) = sp(c).getBoolean("front_cam", false)
    fun buttonSizeDp(c: Context) = sp(c).getInt("btn_size", 54)
    fun idleAlpha(c: Context) = sp(c).getInt("idle_alpha", 55) / 100f
    fun showButton(c: Context) = sp(c).getBoolean("show_btn", true)
    fun notifPanel(c: Context) = sp(c).getBoolean("notif_panel", true)
    fun notifPkgs(c: Context): Set<String> = HashSet(sp(c).getStringSet("notif_pkgs", null) ?: emptySet())
    fun setNotifPkgs(c: Context, pkgs: Set<String>) = sp(c).edit().putStringSet("notif_pkgs", HashSet(pkgs)).apply()
}
