package com.baretal

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Hands(private val svc: AccessibilityService, private val overlay: Overlay) {
    private val rnd = Random()
    @Volatile var human = true
    @Volatile var speed = 3

    private fun fx(v: Float): Float = v.coerceIn(1f, (realSize(svc).x - 2).toFloat())
    private fun fy(v: Float): Float = v.coerceIn(1f, (realSize(svc).y - 2).toFloat())

    private fun run(strokes: List<GestureDescription.StrokeDescription>, pts: List<PointF>): Boolean {
        val hide = overlay.hits(pts)
        if (hide) {
            overlay.setVisible(false)
            Thread.sleep(150)
        }
        val b = GestureDescription.Builder()
        for (s in strokes) b.addStroke(s)
        val latch = CountDownLatch(1)
        var ok = false
        val sent = try {
            svc.dispatchGesture(b.build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) {
                    ok = true
                    latch.countDown()
                }

                override fun onCancelled(d: GestureDescription?) {
                    latch.countDown()
                }
            }, null)
        } catch (e: Exception) {
            false
        }
        if (sent) latch.await(10, TimeUnit.SECONDS)
        if (hide) overlay.setVisible(true)
        return ok
    }

    private fun point(x: Float, y: Float): Path {
        val p = Path()
        p.moveTo(fx(x), fy(y))
        return p
    }

    fun tapAt(x: Float, y: Float, ms: Long = 60L): Boolean {
        val st = GestureDescription.StrokeDescription(point(x, y), 0L, ms)
        return run(listOf(st), listOf(PointF(fx(x), fy(y))))
    }

    fun tap(r: Rect): Boolean = tapAt(r.exactCenterX(), r.exactCenterY(), 60L)

    fun longPress(r: Rect): Boolean = tapAt(r.exactCenterX(), r.exactCenterY(), 900L)

    fun doubleTap(r: Rect): Boolean {
        val x = r.exactCenterX()
        val y = r.exactCenterY()
        val a = GestureDescription.StrokeDescription(point(x, y), 0L, 50L)
        val b = GestureDescription.StrokeDescription(point(x, y), 170L, 50L)
        return run(listOf(a, b), listOf(PointF(fx(x), fy(y))))
    }

    fun tapXY(xk: Int, yk: Int): Boolean {
        val s = realSize(svc)
        return tapAt(xk.coerceIn(0, 1000) * s.x / 1000f, yk.coerceIn(0, 1000) * s.y / 1000f, 60L)
    }

    fun scroll(dir: String, power: String, area: Rect?): Boolean {
        val s = realSize(svc)
        val box = Rect(area ?: Rect(0, (s.y * 0.10f).toInt(), s.x, (s.y * 0.92f).toInt()))
        box.intersect(0, 0, s.x, s.y)
        val vertical = dir == "down" || dir == "up"
        var frac = when (power) {
            "small" -> 0.30f
            "big" -> 0.75f
            "fling" -> 0.85f
            else -> 0.55f
        }
        if (!vertical && frac > 0.7f) frac = 0.7f
        val len = (if (vertical) box.height() else box.width()) * frac
        val half = len / 2f
        val mx = box.exactCenterX()
        val my = box.exactCenterY()
        var x1 = mx
        var y1 = my
        var x2 = mx
        var y2 = my
        when (dir) {
            "down" -> { y1 = my + half; y2 = my - half }
            "up" -> { y1 = my - half; y2 = my + half }
            "right" -> { x1 = mx + half; x2 = mx - half }
            "left" -> { x1 = mx - half; x2 = mx + half }
            else -> return false
        }
        var bendX = 0f
        var bendY = 0f
        if (human) {
            val side = (if (vertical) box.width() else box.height()) * 0.04f
            val off = (rnd.nextFloat() - 0.5f) * 2f * side
            if (vertical) { x1 += off; x2 -= off / 2f; bendX = (rnd.nextFloat() - 0.5f) * len * 0.08f }
            else { y1 += off; y2 -= off / 2f; bendY = (rnd.nextFloat() - 0.5f) * len * 0.08f }
        }
        var ms = when (speed) {
            1 -> 650L
            2 -> 420L
            3 -> 260L
            else -> 150L
        }
        if (power == "fling") ms = (ms * 0.6f).toLong().coerceAtLeast(80L)
        if (human) ms = (ms * (0.85f + rnd.nextFloat() * 0.3f)).toLong().coerceAtLeast(60L)
        val ax = fx(x1)
        val ay = fy(y1)
        val bx = fx(x2)
        val by = fy(y2)
        val p = Path()
        p.moveTo(ax, ay)
        if (human) p.quadTo((ax + bx) / 2f + bendX, (ay + by) / 2f + bendY, bx, by) else p.lineTo(bx, by)
        val st = GestureDescription.StrokeDescription(p, 0L, ms)
        return run(listOf(st), listOf(PointF(ax, ay), PointF((ax + bx) / 2f, (ay + by) / 2f), PointF(bx, by)))
    }

    fun pinch(zoomIn: Boolean, area: Rect?): Boolean {
        val s = realSize(svc)
        val m = minOf(s.x, s.y).toFloat()
        val near = m * 0.06f
        val far = m * 0.30f
        val rawX = area?.exactCenterX() ?: (s.x / 2f)
        val rawY = area?.exactCenterY() ?: (s.y / 2f)
        val cx = rawX.coerceIn(far + 10f, maxOf(far + 10f, s.x - far - 10f))
        val cy = rawY.coerceIn(far + 10f, maxOf(far + 10f, s.y - far - 10f))
        val d0 = if (zoomIn) near else far
        val d1 = if (zoomIn) far else near
        val a = Path()
        a.moveTo(fx(cx - d0), fy(cy - d0))
        a.lineTo(fx(cx - d1), fy(cy - d1))
        val b = Path()
        b.moveTo(fx(cx + d0), fy(cy + d0))
        b.lineTo(fx(cx + d1), fy(cy + d1))
        val sa = GestureDescription.StrokeDescription(a, 0L, 500L)
        val sb = GestureDescription.StrokeDescription(b, 0L, 500L)
        return run(listOf(sa, sb), listOf(PointF(cx - d0, cy - d0), PointF(cx + d1, cy + d1)))
    }

    fun click(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var i = 0
        while (n != null && i < 8) {
            if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
            i++
        }
        return false
    }

    fun nodeScroll(node: AccessibilityNodeInfo?, forward: Boolean): Boolean {
        if (node == null) return false
        return node.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    fun type(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun enter(node: AccessibilityNodeInfo?): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val n = node ?: svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun global(name: String): Boolean = when (name) {
        "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        "notifications" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        else -> false
    }

    fun perform(a: JSONObject, el: El?, big: El?, count: Int, pkg: String, alive: () -> Boolean): Boolean {
        val act = a.optString("action")
        val text = a.optString("text")
        val dir = a.optString("direction")
        val power = a.optString("power")
        return when (act) {
            "tap" -> el != null && (if (count >= 2) click(el.node) || tap(el.rect) else tap(el.rect))
            "long_press" -> el != null && longPress(el.rect)
            "double_tap" -> el != null && doubleTap(el.rect)
            "type" -> el != null && type(el.node, text)
            "enter" -> enter(el?.node)
            "tap_xy" -> tapXY(a.optInt("x"), a.optInt("y"))
            "zoom" -> pinch(dir == "in", el?.rect)
            "scroll" -> {
                val sc = if (el != null && el.scrollable) el else big
                val n = a.optInt("count", 1).coerceIn(1, 8)
                var all = true
                for (i in 1..n) {
                    if (!alive()) break
                    val done = scroll(dir, power, sc?.rect) || nodeScroll(sc?.node, dir == "down" || dir == "right")
                    all = all && done
                    if (i < n) Thread.sleep(if (power == "fling") 450L else 300L)
                }
                all
            }
            "open_app" -> openApp(text, pkg)
            "back", "home", "recents", "notifications" -> global(act)
            "wait" -> {
                Thread.sleep(2000)
                true
            }
            else -> false
        }
    }

    fun openApp(name: String, currentPkg: String): Boolean {
        if (name.isBlank()) return false
        val pm = svc.packageManager
        val tr = Locale.forLanguageTag("tr")
        val want = name.trim().lowercase(tr)
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
        fun label(i: ResolveInfo): String = i.loadLabel(pm).toString().lowercase(tr)
        val app = apps.firstOrNull { label(it) == want }
            ?: apps.firstOrNull { label(it).contains(want) }
            ?: return false
        val pkg = app.activityInfo.packageName
        if (pkg == currentPkg) return true
        val launch = pm.getLaunchIntentForPackage(pkg) ?: return false
        svc.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
// BARETAL_SON
