package com.baretal

import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Overlay(private val svc: AccessibilityService) {
    var onPause: () -> Unit = {}
    var onStop: () -> Unit = {}
    var onAnswer: (Boolean) -> Unit = {}

    private val ui = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dens = svc.resources.displayMetrics.density
    private var box: LinearLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var bg: GradientDrawable? = null
    private var title: TextView? = null
    private var msg: TextView? = null
    private var body: LinearLayout? = null
    private var fill: View? = null
    private var barWidth = 0
    private var confirmRow: LinearLayout? = null
    private var pauseBtn: TextView? = null
    private var small = false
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

    private fun dp(v: Int): Int = (v * dens).toInt()

    private fun round(color: Int, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = dp(r).toFloat()
        g.setColor(color)
        return g
    }

    private fun pill(label: String, color: Int, tap: () -> Unit): TextView {
        val t = TextView(svc)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 14f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setPadding(dp(10), dp(10), dp(10), dp(10))
        t.background = round(color, 22)
        t.setOnClickListener { tap() }
        return t
    }

    private fun weighted(): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, -2, 1f)
        p.setMargins(dp(3), dp(6), dp(3), 0)
        return p
    }

    fun show(top: Boolean) {
        ui.post {
            dispose0()
            val s = realSize(svc)
            val width = (s.x * 0.94f).toInt()
            barWidth = width - dp(28)
            val root = LinearLayout(svc)
            root.orientation = LinearLayout.VERTICAL
            root.setPadding(dp(14), dp(10), dp(14), dp(12))
            val g = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors)
            g.cornerRadius = dp(26).toFloat()
            root.background = g

            val head = LinearLayout(svc)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            val t = TextView(svc)
            t.text = "◆ BARETAL"
            t.setTextColor(Color.WHITE)
            t.textSize = 15f
            t.typeface = Typeface.DEFAULT_BOLD
            head.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            val mini = TextView(svc)
            mini.text = "  ▁  "
            mini.setTextColor(Color.WHITE)
            mini.textSize = 18f
            mini.setOnClickListener { toggleSmall() }
            head.addView(mini)
            var dx = 0f
            var dy = 0f
            head.setOnTouchListener { _, e ->
                val p = lp
                if (p != null) {
                    if (e.action == MotionEvent.ACTION_DOWN) {
                        dx = p.x - e.rawX
                        dy = p.y - e.rawY
                    } else if (e.action == MotionEvent.ACTION_MOVE) {
                        p.x = (e.rawX + dx).toInt()
                        p.y = (e.rawY + dy).toInt()
                        try {
                            wm.updateViewLayout(root, p)
                        } catch (ex: Exception) {
                        }
                    }
                }
                true
            }
            root.addView(head)

            val b = LinearLayout(svc)
            b.orientation = LinearLayout.VERTICAL
            val m = TextView(svc)
            m.setTextColor(Color.WHITE)
            m.textSize = 13f
            m.maxLines = 3
            m.text = "Başlıyor…"
            m.setPadding(0, dp(4), 0, dp(6))
            b.addView(m)
            val track = FrameLayout(svc)
            track.background = round(0x44FFFFFF, 4)
            val f = View(svc)
            f.background = round(Color.WHITE, 4)
            track.addView(f, FrameLayout.LayoutParams(0, dp(6)))
            b.addView(track, LinearLayout.LayoutParams(-1, dp(6)))
            root.addView(b)

            val conf = LinearLayout(svc)
            conf.orientation = LinearLayout.HORIZONTAL
            conf.visibility = View.GONE
            conf.addView(pill("✔ Onayla", 0xFF16A34A.toInt()) { conf.visibility = View.GONE; onAnswer(true) }, weighted())
            conf.addView(pill("✖ Reddet", 0xFFB91C1C.toInt()) { conf.visibility = View.GONE; onAnswer(false) }, weighted())
            root.addView(conf)

            val ctl = LinearLayout(svc)
            ctl.orientation = LinearLayout.HORIZONTAL
            val pb = pill("⏸ Duraklat", 0xFFD97706.toInt()) { onPause() }
            ctl.addView(pb, weighted())
            ctl.addView(pill("⏹ Durdur", 0xFFDC2626.toInt()) { onStop() }, weighted())
            root.addView(ctl)

            val p = WindowManager.LayoutParams(width, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT)
            p.gravity = Gravity.TOP or Gravity.START
            p.x = (s.x - width) / 2
            p.y = if (top) dp(30) else s.y - dp(280)
            wm.addView(root, p)
            box = root
            lp = p
            bg = g
            title = t
            msg = m
            body = b
            fill = f
            confirmRow = conf
            pauseBtn = pb
            small = false
        }
    }

    private fun toggleSmall() {
        small = !small
        body?.visibility = if (small) View.GONE else View.VISIBLE
    }

    private fun recolor(to: IntArray) {
        val g = bg ?: return
        val from = colors
        colors = to
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 450L
        a.addUpdateListener { v ->
            val k = v.animatedValue as Float
            val ev = ArgbEvaluator()
            g.colors = intArrayOf(ev.evaluate(k, from[0], to[0]) as Int, ev.evaluate(k, from[1], to[1]) as Int)
        }
        a.start()
    }

    private fun setBar(percent: Int) {
        val f = fill ?: return
        val lpf = f.layoutParams
        lpf.width = barWidth * percent.coerceIn(0, 100) / 100
        f.layoutParams = lpf
    }

    fun step(n: Int, max: Int, text: String) {
        ui.post {
            title?.text = "◆ BARETAL   $n/$max"
            msg?.text = text
            setBar(if (max > 0) n * 100 / max else 0)
            recolor(palette[n % palette.size])
        }
    }

    fun state(kind: String, text: String) {
        ui.post {
            when (kind) {
                "ok" -> { title?.text = "✅ TAMAMLANDI"; recolor(green); setBar(100) }
                "error" -> { title?.text = "❌ DURDU"; recolor(red) }
                "pause" -> { title?.text = "⏸ DURAKLATILDI"; recolor(amber) }
                "run" -> title?.text = "◆ BARETAL"
            }
            msg?.text = text
            pauseBtn?.text = if (kind == "pause") "▶ Devam" else "⏸ Duraklat"
        }
    }

    fun askConfirm(text: String) {
        ui.post {
            title?.text = "⚠ ONAY GEREKİYOR"
            msg?.text = text
            body?.visibility = View.VISIBLE
            confirmRow?.visibility = View.VISIBLE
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
        val b = box
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (e: Exception) {
            }
        }
        box = null
        lp = null
        bg = null
    }
}
// BARETAL_SON
