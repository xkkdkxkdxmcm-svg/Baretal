package com.baretal

import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class Overlay(private val svc: AccessibilityService) {
    var onPause: () -> Unit = {}
    var onStop: () -> Unit = {}
    var onAnswer: (Boolean) -> Unit = {}

    private enum class Mode { FULL, COMPACT, BUBBLE }

    private val ui = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = svc.getSharedPreferences("baretal_overlay", Context.MODE_PRIVATE)
    private val dens = svc.resources.displayMetrics.density

    private var box: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var panelBg: GradientDrawable? = null
    private var bubble: TextView? = null
    private var bubbleBg: GradientDrawable? = null
    private var accent: GradientDrawable? = null
    private var fillBg: GradientDrawable? = null
    private var fill: ClipDrawable? = null
    private var pulse: ValueAnimator? = null
    private var status: TextView? = null
    private var chip: TextView? = null
    private var clock: TextView? = null
    private var msg: TextView? = null
    private var scroll: ScrollView? = null
    private var logList: LinearLayout? = null
    private var handle: View? = null
    private var confirmRow: LinearLayout? = null
    private var pauseBtn: TextView? = null

    private var mode = Mode.FULL
    private var anchorTop = false
    private var panelW = 0
    private var logH = 0
    private var restoreSize: Pair<Int, Int>? = null
    private var percent = 0
    private var seconds = 0L
    private var running = true
    private var colors = intArrayOf(0xFF6D28D9.toInt(), 0xFF2563EB.toInt())

    private val palette = arrayOf(
        intArrayOf(0xFF6D28D9.toInt(), 0xFF2563EB.toInt()),
        intArrayOf(0xFF0EA5E9.toInt(), 0xFF10B981.toInt()),
        intArrayOf(0xFFF59E0B.toInt(), 0xFFEF4444.toInt()),
        intArrayOf(0xFFEC4899.toInt(), 0xFF8B5CF6.toInt()),
        intArrayOf(0xFF14B8A6.toInt(), 0xFF3B82F6.toInt()),
        intArrayOf(0xFFF43F5E.toInt(), 0xFFF97316.toInt()),
        intArrayOf(0xFF22C55E.toInt(), 0xFF06B6D4.toInt()),
        intArrayOf(0xFF6366F1.toInt(), 0xFFD946EF.toInt())
    )
    private val green = intArrayOf(0xFF16A34A.toInt(), 0xFF22D3EE.toInt())
    private val red = intArrayOf(0xFFDC2626.toInt(), 0xFF9F1239.toInt())
    private val amber = intArrayOf(0xFFF59E0B.toInt(), 0xFFEA580C.toInt())

    private val ink = 0xFFF1F5F9.toInt()
    private val muted = 0xFF94A3B8.toInt()
    private val surface = 0xFF1E293B.toInt()

    private val tick = object : Runnable {
        override fun run() {
            if (running) seconds++
            clock?.text = time()
            ui.postDelayed(this, 1000L)
        }
    }

    private fun time(): String = "%02d:%02d".format(seconds / 60, seconds % 60)

    private fun dp(v: Int): Int = (v * dens).toInt()

    private fun round(color: Int, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = dp(r).toFloat()
        g.setColor(color)
        return g
    }

    private fun gradient(r: Int): GradientDrawable {
        val g = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors)
        g.cornerRadius = dp(r).toFloat()
        return g
    }

    private fun ripple(color: Int, r: Int) =
        RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), round(color, r), round(Color.WHITE, r))

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(svc)
        t.text = text
        t.textSize = size
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    private fun button(text: String, color: Int, tap: () -> Unit): TextView {
        val t = label(text, 13f, Color.WHITE, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(8), dp(11), dp(8), dp(11))
        t.background = ripple(color, 12)
        t.setOnClickListener { tap() }
        return t
    }

    private fun icon(text: String, desc: String, tap: () -> Unit): TextView {
        val t = label(text, 14f, ink, true)
        t.gravity = Gravity.CENTER
        t.contentDescription = desc
        t.background = ripple(surface, 9)
        t.setOnClickListener { tap() }
        return t
    }

    private fun weighted(): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, -2, 1f)
        p.setMargins(dp(3), dp(8), dp(3), 0)
        return p
    }

    private fun drag(v: View, start: () -> Unit, move: (Float, Float) -> Unit, tap: () -> Unit = {}) {
        val slop = ViewConfiguration.get(svc).scaledTouchSlop
        var x0 = 0f
        var y0 = 0f
        var moved = false
        v.setOnTouchListener { _, e ->
            val dx = e.rawX - x0
            val dy = e.rawY - y0
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX
                    y0 = e.rawY
                    moved = false
                    start()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) move(dx, dy)
                }
                MotionEvent.ACTION_UP -> if (moved) save() else tap()
            }
            true
        }
    }

    private fun movable(v: View, tap: () -> Unit) {
        var sx = 0
        var sy = 0
        drag(v, { sx = lp?.x ?: 0; sy = lp?.y ?: 0 }, { dx, dy ->
            lp?.let {
                it.x = sx + dx.toInt()
                it.y = sy + (if (anchorTop) dy else -dy).toInt()
                apply()
            }
        }, tap)
    }

    private fun resizable(v: View, both: Boolean) {
        var w0 = 0
        var h0 = 0
        drag(v, { w0 = panelW; h0 = logH }, { dx, dy ->
            restoreSize = null
            resize(if (both) w0 + dx.toInt() else w0, h0 + (if (anchorTop) dy else -dy).toInt())
        })
    }

    private fun maxW(): Int = realSize(svc).x - dp(8)
    private fun maxLog(): Int = (realSize(svc).y * 0.48f).toInt()

    private fun resize(w: Int, h: Int) {
        val max = maxW()
        panelW = w.coerceIn(minOf(dp(250), max), max)
        logH = h.coerceIn(0, maxLog())
        scroll?.let {
            it.layoutParams.height = logH
            it.visibility = if (logH < dp(20)) View.GONE else View.VISIBLE
            it.requestLayout()
        }
        apply()
    }

    private fun apply() {
        val root = box ?: return
        val p = lp ?: return
        val s = realSize(svc)
        p.width = if (mode == Mode.BUBBLE) dp(62) else panelW
        p.x = p.x.coerceIn(0, maxOf(0, s.x - p.width))
        p.y = p.y.coerceIn(0, maxOf(0, s.y - root.height))
        try {
            wm.updateViewLayout(root, p)
        } catch (e: Exception) {
        }
    }

    private fun save() {
        val e = prefs.edit().putInt("w", panelW).putInt("h", logH)
        lp?.let { e.putInt("x", it.x).putFloat("alpha", it.alpha) }
        e.apply()
    }

    private fun setMode(m: Mode) {
        mode = m
        panel?.visibility = if (m == Mode.BUBBLE) View.GONE else View.VISIBLE
        bubble?.visibility = if (m == Mode.BUBBLE) View.VISIBLE else View.GONE
        val detail = if (m == Mode.FULL) View.VISIBLE else View.GONE
        msg?.visibility = detail
        handle?.visibility = detail
        scroll?.visibility = if (m == Mode.FULL && logH >= dp(20)) View.VISIBLE else View.GONE
        apply()
    }

    private fun toggleMax() {
        val old = restoreSize
        setMode(Mode.FULL)
        if (old != null) {
            restoreSize = null
            resize(old.first, old.second)
        } else {
            restoreSize = Pair(panelW, logH)
            resize(maxW(), maxLog())
        }
        save()
    }

    private fun cycleAlpha() {
        val p = lp ?: return
        p.alpha = when {
            p.alpha > 0.9f -> 0.8f
            p.alpha > 0.7f -> 0.6f
            else -> 1f
        }
        apply()
        save()
    }

    fun show(top: Boolean) {
        ui.post {
            dispose0()
            anchorTop = top
            val max = maxW()
            panelW = prefs.getInt("w", (realSize(svc).x * 0.94f).toInt()).coerceIn(minOf(dp(250), max), max)
            logH = prefs.getInt("h", dp(90)).coerceIn(0, maxLog())
            percent = 0
            seconds = 0L
            running = true
            restoreSize = null

            val p = WindowManager.LayoutParams(panelW, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT)
            p.gravity = (if (top) Gravity.TOP else Gravity.BOTTOM) or Gravity.START
            p.x = prefs.getInt("x", (realSize(svc).x - panelW) / 2)
            p.y = if (top) dp(30) else dp(20)
            p.alpha = prefs.getFloat("alpha", 1f)

            val root = FrameLayout(svc)
            val card = LinearLayout(svc)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(12), dp(6), dp(12), dp(12))
            val cardBg = round(0xF50B1120.toInt(), 22)
            cardBg.setStroke(dp(1), colors[0])
            card.background = cardBg
            card.elevation = dp(10).toFloat()

            // Boyutlandırma çubuğu: ortadan yükseklik, sağ köşeden genişlik + yükseklik
            val bar = FrameLayout(svc)
            val grabArea = FrameLayout(svc)
            val grab = View(svc)
            grab.background = round(0xFF475569.toInt(), 3)
            grabArea.addView(grab, FrameLayout.LayoutParams(dp(44), dp(5), Gravity.CENTER))
            bar.addView(grabArea, FrameLayout.LayoutParams(-1, dp(24)))
            val corner = label("⤡", 16f, muted, true)
            corner.gravity = Gravity.CENTER
            corner.contentDescription = "Boyutlandır"
            bar.addView(corner, FrameLayout.LayoutParams(dp(40), dp(24), Gravity.END))
            resizable(grabArea, false)
            resizable(corner, true)

            // Başlık
            val head = LinearLayout(svc)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            head.setPadding(0, dp(4), 0, dp(4))
            val d = round(colors[1], 6)
            val dotView = View(svc)
            dotView.background = d
            head.addView(dotView, LinearLayout.LayoutParams(dp(9), dp(9)))
            val brand = label("BARETAL", 14f, ink, true)
            brand.letterSpacing = 0.08f
            brand.maxLines = 1
            brand.setPadding(dp(8), dp(4), 0, dp(4))
            head.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
            val tools = listOf(
                icon("◐", "Saydamlık") { cycleAlpha() },
                icon("⛶", "Büyüt veya geri al") { toggleMax() },
                icon("—", "Küçük görünüm") {
                    setMode(if (mode == Mode.COMPACT) Mode.FULL else Mode.COMPACT)
                },
                icon("●", "Baloncuk") { setMode(Mode.BUBBLE) }
            )
            for (t in tools) {
                val q = LinearLayout.LayoutParams(dp(32), dp(30))
                q.leftMargin = dp(4)
                head.addView(t, q)
            }
            var lastTap = 0L
            movable(head) {
                val now = System.currentTimeMillis()
                if (now - lastTap < 300L) toggleMax()
                lastTap = now
            }

            // Durum satırı
            val info = LinearLayout(svc)
            info.orientation = LinearLayout.HORIZONTAL
            info.gravity = Gravity.CENTER_VERTICAL
            val st = label("Çalışıyor", 12f, muted, true)
            info.addView(st, LinearLayout.LayoutParams(0, -2, 1f))
            val ch = label("Adım 0", 11f, ink, true)
            ch.setPadding(dp(8), dp(3), dp(8), dp(3))
            ch.background = round(surface, 8)
            info.addView(ch)
            val ck = label("00:00", 12f, muted)
            ck.typeface = Typeface.MONOSPACE
            ck.setPadding(dp(8), 0, 0, 0)
            info.addView(ck)

            val lineBg = gradient(3)
            val clip = ClipDrawable(lineBg, Gravity.START, ClipDrawable.HORIZONTAL)
            val track = View(svc)
            track.background = round(surface, 3)
            val progress = View(svc)
            progress.background = clip
            val meter = FrameLayout(svc)
            meter.addView(track, FrameLayout.LayoutParams(-1, dp(6)))
            meter.addView(progress, FrameLayout.LayoutParams(-1, dp(6)))

            val m = label("Başlıyor…", 14f, ink)
            m.maxLines = 3
            m.ellipsize = TextUtils.TruncateAt.END
            m.setPadding(0, dp(8), 0, dp(6))

            val list = LinearLayout(svc)
            list.orientation = LinearLayout.VERTICAL
            list.setPadding(dp(10), dp(6), dp(10), dp(6))
            val sc = ScrollView(svc)
            sc.background = round(0xFF020617.toInt(), 10)
            sc.addView(list)

            val conf = LinearLayout(svc)
            conf.orientation = LinearLayout.HORIZONTAL
            conf.visibility = View.GONE
            conf.addView(button("✔ Onayla", 0xFF15803D.toInt()) { answer(true) }, weighted())
            conf.addView(button("✖ Reddet", 0xFFB91C1C.toInt()) { answer(false) }, weighted())

            val ctl = LinearLayout(svc)
            ctl.orientation = LinearLayout.HORIZONTAL
            val pb = button("⏸ Duraklat", 0xFF334155.toInt()) { onPause() }
            ctl.addView(pb, weighted())
            ctl.addView(button("⏹ Durdur", 0xFFB91C1C.toInt()) { onStop() }, weighted())

            if (!top) card.addView(bar)
            card.addView(head)
            card.addView(info)
            card.addView(meter, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
            card.addView(m)
            card.addView(sc, LinearLayout.LayoutParams(-1, logH))
            card.addView(conf)
            card.addView(ctl)
            if (top) card.addView(bar)

            val bubbleShape = round(0xF50B1120.toInt(), 31)
            bubbleShape.setStroke(dp(3), colors[0])
            val bub = label("0%", 14f, ink, true)
            bub.gravity = Gravity.CENTER
            bub.background = bubbleShape
            movable(bub) { setMode(Mode.FULL) }

            root.addView(card, FrameLayout.LayoutParams(-1, -2))
            root.addView(bub, FrameLayout.LayoutParams(dp(62), dp(62)))

            box = root
            lp = p
            panel = card
            panelBg = cardBg
            bubble = bub
            bubbleBg = bubbleShape
            accent = d
            fillBg = lineBg
            fill = clip
            status = st
            chip = ch
            clock = ck
            msg = m
            scroll = sc
            logList = list
            handle = bar
            confirmRow = conf
            pauseBtn = pb

            wm.addView(root, p)
            setMode(Mode.FULL)

            val anim = ValueAnimator.ofFloat(1f, 0.25f)
            anim.duration = 800L
            anim.repeatCount = ValueAnimator.INFINITE
            anim.repeatMode = ValueAnimator.REVERSE
            anim.addUpdateListener { dotView.alpha = it.animatedValue as Float }
            anim.start()
            pulse = anim
            ui.postDelayed(tick, 1000L)
        }
    }

    private fun answer(yes: Boolean) {
        confirmRow?.visibility = View.GONE
        msg?.maxLines = 3
        addLog(if (yes) "Onaylandı" else "Reddedildi")
        onAnswer(yes)
    }

    private fun addLog(text: String) {
        val list = logList ?: return
        val t = label("${time()}  $text", 12f, muted)
        t.setPadding(0, dp(2), 0, dp(2))
        list.addView(t)
        if (list.childCount > 60) list.removeViewAt(0)
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun recolor(to: IntArray) {
        if (box == null) return
        val from = colors
        colors = to
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 450L
        a.addUpdateListener { v ->
            val k = v.animatedValue as Float
            val ev = ArgbEvaluator()
            val c0 = ev.evaluate(k, from[0], to[0]) as Int
            val c1 = ev.evaluate(k, from[1], to[1]) as Int
            fillBg?.colors = intArrayOf(c0, c1)
            panelBg?.setStroke(dp(1), c0)
            bubbleBg?.setStroke(dp(3), c0)
            accent?.setColor(c1)
        }
        a.start()
    }

    private fun setBar(value: Int) {
        percent = value.coerceIn(0, 100)
        fill?.setLevel(percent * 100)
        bubble?.text = "$percent%"
    }

    fun step(n: Int, max: Int, text: String) {
        ui.post {
            chip?.text = "Adım $n/$max"
            msg?.text = text
            setBar(if (max > 0) n * 100 / max else 0)
            addLog(text)
            recolor(palette[abs(n % palette.size)])
        }
    }

    fun state(kind: String, text: String) {
        ui.post {
            running = kind == "run"
            when (kind) {
                "ok" -> { status?.text = "✅ Tamamlandı"; recolor(green); setBar(100); bubble?.text = "✓" }
                "error" -> { status?.text = "❌ Durdu"; recolor(red); bubble?.text = "✕" }
                "pause" -> { status?.text = "⏸ Duraklatıldı"; recolor(amber); bubble?.text = "⏸" }
                "run" -> { status?.text = "Çalışıyor"; bubble?.text = "$percent%" }
            }
            if (kind == "ok" || kind == "error") {
                confirmRow?.visibility = View.GONE
                msg?.maxLines = 3
            }
            msg?.text = text
            addLog(text)
            pauseBtn?.text = if (kind == "pause") "▶ Devam" else "⏸ Duraklat"
        }
    }

    fun askConfirm(text: String) {
        ui.post {
            status?.text = "⚠ Onay gerekiyor"
            msg?.maxLines = 10
            msg?.text = text
            confirmRow?.visibility = View.VISIBLE
            setMode(Mode.FULL)
            addLog(text)
            recolor(amber)
        }
    }

    fun setVisible(v: Boolean) {
        val latch = CountDownLatch(1)
        ui.post {
            box?.visibility = if (v) View.VISIBLE else View.GONE
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    private fun bounds(): Rect? {
        var r: Rect? = null
        val latch = CountDownLatch(1)
        ui.post {
            val b = box
            if (b != null && b.visibility == View.VISIBLE && b.width > 0) {
                val loc = IntArray(2)
                b.getLocationOnScreen(loc)
                r = Rect(loc[0], loc[1], loc[0] + b.width, loc[1] + b.height)
            }
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return r
    }

    fun hits(pts: List<PointF>): Boolean {
        val r = bounds() ?: return false
        r.inset(-dp(16), -dp(16))
        return pts.any { r.contains(it.x.toInt(), it.y.toInt()) }
    }

    fun dispose() {
        ui.post { dispose0() }
    }

    private fun dispose0() {
        ui.removeCallbacks(tick)
        pulse?.cancel()
        pulse = null
        val b = box
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (e: Exception) {
            }
        }
        box = null
        lp = null
        panel = null
        panelBg = null
        bubble = null
        bubbleBg = null
    }
}
// BARETAL_SON
