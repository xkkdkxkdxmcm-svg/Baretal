package com.baretal

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class El(val node: AccessibilityNodeInfo, val rect: Rect, val label: String, val scrollable: Boolean)

@Suppress("DEPRECATION")
fun realSize(ctx: Context): Point {
    val p = Point()
    (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(p)
    return p
}

class Screen(private val svc: AccessibilityService, private val overlay: Overlay) {
    var pkg = ""
        private set

    fun read(): List<El> {
        val out = ArrayList<El>()
        pkg = ""
        val size = realSize(svc)
        val wins: List<AccessibilityWindowInfo> = try {
            svc.windows ?: emptyList<AccessibilityWindowInfo>()
        } catch (e: Exception) {
            emptyList<AccessibilityWindowInfo>()
        }
        val roots = ArrayList<AccessibilityNodeInfo>()
        for (w in wins.sortedByDescending { if (it.isFocused) 2 else if (it.isActive) 1 else 0 }) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION &&
                w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            val r = w.root ?: continue
            val p = r.packageName?.toString() ?: ""
            if (p == svc.packageName) continue
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && p == "com.android.systemui") continue
            if (pkg.isEmpty()) pkg = p
            roots.add(r)
        }
        if (roots.isEmpty()) {
            val r = svc.rootInActiveWindow
            if (r != null) {
                pkg = r.packageName?.toString() ?: ""
                if (pkg != svc.packageName) roots.add(r)
            }
        }
        for (r in roots) walk(r, out, size, 0)
        return out
    }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<El>, s: Point, depth: Int) {
        if (out.size >= 300 || depth > 60) return
        if (n.isVisibleToUser) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.intersect(0, 0, s.x, s.y) && r.width() > 2 && r.height() > 2) {
                var t = textOf(n)
                val tappable = n.isClickable || n.isLongClickable
                if (t.isEmpty() && tappable) t = childText(n, 0)
                val flags = buildString {
                    if (n.isClickable) append(" tıklanır")
                    if (n.isLongClickable) append(" uzunbasılır")
                    if (n.isEditable) append(" yazılabilir")
                    if (n.isScrollable) append(" kaydırılır")
                    if (n.isCheckable) append(if (n.isChecked) " işaretli" else " işaretsiz")
                    if (n.isSelected) append(" seçili")
                }
                if (t.isNotEmpty() || flags.isNotEmpty()) {
                    val cls = n.className?.toString()?.substringAfterLast('.') ?: ""
                    val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
                    val x = r.centerX() * 1000 / s.x
                    val y = r.centerY() * 1000 / s.y
                    out.add(El(n, r, "\"$t\" $cls $id$flags @$x,$y", n.isScrollable))
                }
            }
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, out, s, depth + 1) }
    }

    private fun textOf(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return "••••"
        val parts = ArrayList<String>()
        n.text?.let { parts.add(it.toString()) }
        n.contentDescription?.let { parts.add(it.toString()) }
        if (parts.isEmpty() && n.isEditable) n.hintText?.let { parts.add("ipucu:$it") }
        if (Build.VERSION.SDK_INT >= 30) n.stateDescription?.let { parts.add("($it)") }
        if (Build.VERSION.SDK_INT >= 28) n.tooltipText?.let { parts.add(it.toString()) }
        return parts.filter { it.isNotBlank() }.distinct().joinToString(" | ")
            .replace('\n', ' ').trim().take(140)
    }

    private fun childText(n: AccessibilityNodeInfo, depth: Int): String {
        if (depth > 3) return ""
        val found = ArrayList<String>()
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = textOf(c)
            if (t.isNotEmpty()) found.add(t) else {
                val d = childText(c, depth + 1)
                if (d.isNotEmpty()) found.add(d)
            }
            if (found.size >= 4) break
        }
        return found.joinToString(" / ").take(140)
    }

    fun signature(els: List<El>): String =
        pkg + ":" + els.size + ":" + els.joinToString("|") { it.label }.hashCode()

    fun settled(): List<El> {
        var els = read()
        for (i in 1..4) {
            Thread.sleep(350)
            val before = signature(els)
            els = read()
            if (signature(els) == before) break
        }
        return els
    }

    fun biggestScrollable(els: List<El>): El? =
        els.filter { it.scrollable }.maxByOrNull { it.rect.width().toLong() * it.rect.height() }

    fun screenshot(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        var result: String? = null
        val latch = CountDownLatch(1)
        overlay.setVisible(false)
        Thread.sleep(150)
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                        try {
                            val hb = shot.hardwareBuffer
                            val bmp = Bitmap.wrapHardwareBuffer(hb, shot.colorSpace)
                            if (bmp != null) {
                                val soft = bmp.copy(Bitmap.Config.ARGB_8888, false)
                                if (soft != null) {
                                    val w = 720
                                    val small = Bitmap.createScaledBitmap(soft, w, soft.height * w / soft.width, true)
                                    val out = ByteArrayOutputStream()
                                    small.compress(Bitmap.CompressFormat.JPEG, 65, out)
                                    result = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                }
                            }
                            hb.close()
                        } catch (e: Exception) {
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                })
            latch.await(6, TimeUnit.SECONDS)
        } catch (e: Exception) {
        }
        overlay.setVisible(true)
        return result
    }
}
// BARETAL_SON
