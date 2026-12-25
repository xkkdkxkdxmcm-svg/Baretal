package com.baretal

import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import kotlin.math.sin

class Overlay(private val svc: AccessibilityService) {
    var onPause: () -> Unit = {}
    var onStop: () -> Unit = {}
    var onAnswer: (Boolean) -> Unit = {}

    private enum class Mode { FULL, COMPACT, BUBBLE }
    private enum class Shape { PANEL, BAR, BUBBLE }

    private val ui = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = svc.getSharedPreferences("baretal_overlay", Context.MODE_PRIVATE)
    private val dens = svc.resources.displayMetrics.density

    private var box: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var panelWater: Water? = null
    private var barWater: Water? = null
    private var bubbleWater: Water? = null
    private var bubble: TextView? = null
    private var accent: GradientDrawable? = null
    private val live = intArrayOf(0, 0)
    private var fx = true
    private var phase = 0f
    private var lastFrame = 0L
    private var rise: ValueAnimator? = null
    private val tau = 6.2831855f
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

    // Akan su efekti: panel, ilerleme çubuğu ve baloncuk
    private inner class Water(private val shape: Shape, private val radius: Float) : Drawable() {
        var fraction = 1f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val clip = Path()
        private val rect = RectF()
        private val matrix = Matrix()
        private var shader: LinearGradient? = null
        private var key = intArrayOf(0, 0, 0)

        private fun foam(c: Int): Int = ArgbEvaluator().evaluate(0.35f, c, Color.WHITE) as Int

        private fun flow(w: Float): Shader {
            val now = intArrayOf(w.toInt(), live[0], live[1])
            var sh = shader
            if (sh == null || !now.contentEquals(key)) {
                key = now
                sh = LinearGradient(0f, 0f, w, w * 0.3f,
                    intArrayOf(live[0], foam(live[0]), live[1], foam(live[1]), live[0]),
                    null, Shader.TileMode.REPEAT)
                shader = sh
            }
            val t = (phase * 0.35f) % 1f
            matrix.setTranslate(t * w, t * w * 0.3f)
            sh.setLocalMatrix(matrix)
            return sh
        }

        private fun tide(c: Canvas, w: Float, h: Float, top: Float, amp: Float, length: Float, speed: Float, alpha: Int) {
            val a = if (fx) amp else 0f
            val gap = dp(4).toFloat()
            path.reset()
            path.moveTo(0f, h)
            var x = 0f
            while (x < w + gap) {
                path.lineTo(x, top + a * sin((x / (w * length) + phase * speed) * tau))
                x += gap
            }
            path.lineTo(x, h)
            path.close()
            paint.alpha = alpha
            c.drawPath(path, paint)
        }

        private fun stream(c: Canvas, w: Float, h: Float) {
            val end = w * fraction
            val a = if (fx && fraction < 1f) dp(3).toFloat() else 0f
            val gap = dp(2).toFloat()
            path.reset()
            path.moveTo(0f, 0f)
            var y = 0f
            while (y <= h) {
                path.lineTo(end + a * sin((y / h + phase * 1.4f) * tau), y)
                y += gap
            }
            path.lineTo(end, h)
            path.lineTo(0f, h)
            path.close()
            paint.alpha = 255
            c.drawPath(path, paint)
            c.save()
            c.clipPath(path)
            paint.shader = null
            paint.color = Color.WHITE
            tide(c, end, h, h * 0.55f, dp(2).toFloat(), 0.35f, -0.9f, 70)
            c.restore()
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            rect.set(0f, 0f, w, h)
            clip.reset()
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = if (shape == Shape.BAR) surface else 0xF50B1120.toInt()
            canvas.drawPath(clip, paint)

            canvas.save()
            canvas.clipPath(clip)
            paint.color = Color.BLACK
            paint.shader = flow(w)
            when (shape) {
                Shape.PANEL -> if (fx) {
                    tide(canvas, w, h, h - dp(38), dp(8).toFloat(), 1.1f, 0.22f, 50)
                    tide(canvas, w, h, h - dp(24), dp(6).toFloat(), 0.8f, -0.33f, 45)
                }
                Shape.BAR -> if (fraction > 0f) stream(canvas, w, h)
                Shape.BUBBLE -> {
                    val top = h * (1f - fraction)
                    tide(canvas, w, h, top, dp(4).toFloat(), 0.9f, 0.6f, 130)
                    tide(canvas, w, h, top + dp(3), dp(3).toFloat(), 0.7f, -0.8f, 190)
                }
            }
            canvas.restore()

            if (shape != Shape.BAR) {
                val line = dp(if (shape == Shape.PANEL) 2 else 3).toFloat()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = line
                paint.color = Color.BLACK
                paint.shader = flow(w)
                rect.inset(line / 2, line / 2)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }

        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, radius)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun repaint() {
        panelWater?.invalidateSelf()
        barWater?.invalidateSelf()
        bubbleWater?.invalidateSelf()
    }

    // Yalnızca görev çalışırken akar (saniyede ~30 kare)
    private val frame = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (fx && running && box?.visibility == View.VISIBLE) {
                phase += (now - lastFrame).coerceAtMost(100L) / 1000f
                repaint()
            }
            lastFrame = now
            ui.postDelayed(this, 33L)
        }
    }

    private fun toggleFx() {
        fx = !fx
        prefs.edit().putBoolean("fx", fx).apply()
        repaint()
    }

    private fun time(): String = "%02d:%02d".format(seconds / 60, seconds % 60)

    private fun dp(v: Int): Int = (v * dens).toInt()

    private fun round(color: Int, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = dp(r).toFloat()
        g.setColor(color)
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
        panelW = w.coerceIn(minOf(dp(280), max), max)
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
            panelW = prefs.getInt("w", (realSize(svc).x * 0.94f).toInt()).coerceIn(minOf(dp(280), max), max)
            logH = prefs.getInt("h", dp(90)).coerceIn(0, maxLog())
            percent = 0
            seconds = 0L
            running = true
            restoreSize = null

            val p = WindowManager.LayoutParams(panelW, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT)
            p.gravity = (if (top) Gravity.TOP else Gravity.BOTTOM) or Gravity.START
            p.x = prefs.getInt("x", (realSize(svc).x - panelW) / 2)
            p.y = if (top) dp(30) else dp(20)
            p.alpha = prefs.getFloat("alpha", 1f)

            val root = FrameLayout(svc)
            val card = LinearLayout(svc)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(12), dp(6), dp(12), dp(12))
            fx = prefs.getBoolean("fx", true)
            live[0] = colors[0]
            live[1] = colors[1]
            val cardWater = Water(Shape.PANEL, dp(22).toFloat())
            card.background = cardWater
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
                icon("≋", "Su efektini aç veya kapat") { toggleFx() },
                icon("◐", "Saydamlık") { cycleAlpha() },
                icon("⛶", "Büyüt veya geri al") { toggleMax() },
                icon("—", "Küçük görünüm") {
                    setMode(if (mode == Mode.COMPACT) Mode.FULL else Mode.COMPACT)
                },
                icon("●", "Baloncuk") { setMode(Mode.BUBBLE) }
            )
            for (t in tools) {
                val q = LinearLayout.LayoutParams(dp(28), dp(30))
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

            val liquid = Water(Shape.BAR, dp(8).toFloat())
            liquid.fraction = 0f
            val meter = View(svc)
            meter.background = liquid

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
            card.addView(meter, LinearLayout.LayoutParams(-1, dp(16)).apply { topMargin = dp(6) })
            card.addView(m)
            card.addView(sc, LinearLayout.LayoutParams(-1, logH))
            card.addView(conf)
            card.addView(ctl)
            if (top) card.addView(bar)

            val drop = Water(Shape.BUBBLE, dp(31).toFloat())
            drop.fraction = 0f
            val bub = label("0%", 14f, Color.WHITE, true)
            bub.gravity = Gravity.CENTER
            bub.setShadowLayer(6f, 0f, 1f, Color.BLACK)
            bub.background = drop
            movable(bub) { setMode(Mode.FULL) }

            root.addView(card, FrameLayout.LayoutParams(-1, -2))
            root.addView(bub, FrameLayout.LayoutParams(dp(62), dp(62)))

            box = root
            lp = p
            panel = card
            panelWater = cardWater
            bubble = bub
            bubbleWater = drop
            accent = d
            barWater = liquid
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
            anim.addUpdateListener { dotView.alpha = if (fx && running) it.animatedValue as Float else 1f }
            anim.start()
            pulse = anim
            ui.postDelayed(tick, 1000L)
            lastFrame = SystemClock.uptimeMillis()
            ui.post(frame)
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
            live[0] = c0
            live[1] = c1
            accent?.setColor(c1)
            repaint()
        }
        a.start()
    }

    private fun setBar(value: Int) {
        percent = value.coerceIn(0, 100)
        rise?.cancel()
        val from = barWater?.fraction ?: 0f
        val anim = ValueAnimator.ofFloat(from, percent / 100f)
        anim.duration = 700L
        anim.addUpdateListener {
            val f = it.animatedValue as Float
            barWater?.fraction = f
            bubbleWater?.fraction = f
            repaint()
        }
        anim.start()
        rise = anim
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
        ui.removeCallbacks(frame)
        rise?.cancel()
        rise = null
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
        panelWater = null
        barWater = null
        bubble = null
        bubbleWater = null
    }
}
// BARETAL_SON
