package home.bondcast

import android.content.Context
import android.graphics.*
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/** A local, remote-first reader. Opening it leaves the receiver and its Surface alive. */
class AboutView(context: Context, mode: MirrorMode, private val close: () -> Unit) : View(context) {
    private val mint = 0xff66eed4.toInt()
    private val white = 0xfff5faff.toInt()
    private val muted = 0xffa6bdd2.toInt()
    private val night = 0xff091528.toInt()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 21f
        color = 0xffdeebf5.toInt()
    }
    private data class Item(val label: String, val title: String, val file: String)
    private val items = listOf(
        Item("关于 BondCast", "BondCast   /   v${BuildConfig.VERSION_NAME}", ""),
        Item("第三方组件", "组件、作者与版权声明", "components"),
        Item("GNU GPL v3", "BondCast、UxPlay 与 Playfair", "UxPlay"),
        Item("GNU LGPL v2.1", "libplist、libcnary 与部分接收代码", "libplist"),
        Item("Apache 2.0", "OpenSSL、AndroidX、Kotlin 与 Guava", "OpenSSL"),
        Item("MIT 与其他声明", "llhttp、jsmn、time64 等", "additional")
    )
    private val edition = if (BuildConfig.FLAVOR == "legacy") "Android 5 兼容版" else "标准版"
    private val sources = if ("-rc" in BuildConfig.VERSION_NAME)
        "测试版对应源码见随附的 BondCast-${BuildConfig.VERSION_NAME}-source.zip"
    else "github.com/tlpower/BondCast/releases/tag/v${BuildConfig.VERSION_NAME}"
    private val summary = """$edition   ·   镜像设置   ${mode.resolution}   /   ${mode.fps} 帧/秒

© 2026 BondCast contributors
本程序按 GNU GPL 第 3 版发布。你可以依照该许可使用、修改和再分发本程序。在适用法律允许的范围内，本程序不提供任何担保。许可全文可在左侧查阅。

对应源码与安装包
$sources

仅在可信的家庭网络中使用。本版没有投屏密码。
本项目为独立实现，未获得苹果官方认证。"""
    private var index = 0
    private var reading = false
    private var offset = 0
    private val viewport = 374
    private lateinit var body: StaticLayout
    private val last get() = (body.height - viewport).coerceAtLeast(0)

    init { isClickable = true; select(0) }

    private fun select(i: Int) {
        index = i.coerceIn(items.indices)
        val item = items[index]
        val content = if (item.file.isEmpty()) summary else
            context.assets.open("licenses/${item.file}.txt").bufferedReader().use { it.readText().trim() }
        body = if (Build.VERSION.SDK_INT >= 23) {
            StaticLayout.Builder.obtain(content, 0, content.length, text, 740)
                .setLineSpacing(5f, 1f).setIncludePad(false).build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(content, text, 740, Layout.Alignment.ALIGN_NORMAL, 1f, 5f, false)
        }
        offset = 0
        reading = false
        contentDescription = item.title
        invalidate()
    }

    private fun advance(dir: Int) {
        if (!reading) select(index + dir)
        else {
            val y = (offset + dir * (viewport - 42)).coerceIn(0, last)
            offset = if (y == last) last else body.getLineTop(body.getLineForVertical(y))
            invalidate()
        }
    }

    fun back() {
        if (reading) { reading = false; invalidate() } else close()
    }

    fun key(code: Int, repeat: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> advance(-1)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> advance(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (repeat == 0) back()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                if (repeat == 0) { reading = true; invalidate() }
            KeyEvent.KEYCODE_BACK -> return false
        }
        return true
    }

    private val scale get() = minOf(width / 1280f, height / 720f)
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && scale > 0) {
            val x = (event.x - width / 2) / scale + 640
            val y = (event.y - height / 2) / scale + 360
            when {
                y > 596 -> back()
                x < 370 && y in 143f..574f -> select(((y - 143) / 72).toInt())
                x >= 370 -> { reading = true; advance(if (y < 340) -1 else 1) }
            }
            performClick()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(c: Canvas) {
        c.drawColor(night)
        c.save()
        c.translate((width-1280*scale)/2, (height-720*scale)/2)
        c.scale(scale, scale)
        fun label(s: String, x: Int, y: Int, size: Int, color: Int, bold: Boolean = false) {
            ink.color = color
            ink.textSize = size.toFloat()
            ink.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(s, x.toFloat(), y.toFloat(), ink)
        }
        context.getDrawable(R.drawable.logo)?.apply { setBounds(70,46,126,102); draw(c) }
        label("关于与开源许可",140,86,32,white,true)
        label("BondCast   /   v${BuildConfig.VERSION_NAME}",992,82,22,muted)
        for ((i,item) in items.withIndex()) {
            val y = 145 + 72*i
            if (index == i) {
                ink.color = if (reading) 0xff17334a.toInt() else mint
                c.drawRoundRect(80f,y.toFloat(),346f,y+60f,14f,14f,ink)
            }
            label(item.label,101,y+38,22,when {
                index != i -> muted
                reading -> mint
                else -> night
            },index == i)
        }
        ink.color = 0xff10253c.toInt()
        c.drawRoundRect(372f,135f,1200f,588f,20f,20f,ink)
        label(items[index].title,404,181,24,mint,true)
        c.save()
        c.translate(404f,199f)
        val bottom = if (offset == last) viewport else
            body.getLineTop(body.getLineForVertical(offset + viewport)) - offset
        c.clipRect(0,0,744,bottom)
        c.translate(0f,-offset.toFloat())
        body.draw(c)
        c.restore()
        if (last > 0) {
            val thumb = maxOf(22f, viewport.toFloat()*viewport/body.height)
            val top = 199f + offset.toFloat()/last*(viewport-thumb)
            ink.color = 0xff28445b.toInt()
            c.drawRoundRect(1170f,199f,1176f,199f+viewport,3f,3f,ink)
            ink.color = if (reading) mint else muted
            c.drawRoundRect(1170f,top,1176f,top+thumb,3f,3f,ink)
        }
        label(if (reading) "上下键  翻页      左键  返回目录" else "上下键  选择      确定键  阅读",84,652,21,muted)
        label(if (reading) "返回键  返回目录" else "返回键  回到投屏",1020,652,21,muted)
        c.restore()
    }
}
