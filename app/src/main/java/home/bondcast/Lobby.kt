package home.bondcast

import android.content.Context
import android.graphics.*
import android.view.View
import android.view.MotionEvent

/** Draw in a 1280×720 safe area so labels stay readable at TV viewing distance. */
class Lobby(context: Context) : View(context) {
    var onAbout: () -> Unit = {}
    private var aboutPressed = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val scale = minOf(width / 1280f, height / 720f)
        val inside = (event.x - width / 2) / scale + 640 in 553f..804f &&
            (event.y - height / 2) / scale + 360 in 612f..666f
        if (event.actionMasked == MotionEvent.ACTION_DOWN) aboutPressed = inside
        if (!aboutPressed) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && inside) onAbout()
        return true
    }

    var busy = true
    var alternate = false
    var mode = MirrorMode()
    private val fullHd get() = mode.height == 1080
    var contact = 0
        set(value) { field = value; invalidate() }
    var mirrorStatus: String? = null
        set(value) { field = value; invalidate() }
    private var address: String? = null
    private var air = false
    private var dlna = false
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val white = 0xfff6faff.toInt()
    private val muted = 0xffb2c6dc.toInt()
    private val mint = 0xff6df1ce.toInt()
    private val amber = 0xffffc681.toInt()

    fun update(ip: String?, a: Boolean, d: Boolean, loading: Boolean) {
        address = ip
        busy = loading
        air = a
        dlna = d
        invalidate()
    }

    private fun color(c: Int): Paint = ink.apply {
        shader = null
        style = Paint.Style.FILL
        color = c
    }
    private fun Canvas.label(s: String, x: Int, y: Int, size: Int, c: Int = white, bold: Boolean = false) {
        color(c)
        ink.textSize = size.toFloat()
        ink.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        drawText(s,x.toFloat(),y.toFloat(),ink)
    }
    private fun Canvas.rect(x: Int,y: Int,w: Int,h: Int,r: Int, c: Int) {
        drawRoundRect(x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+h).toFloat(),r.toFloat(),r.toFloat(),color(c))
    }
    private fun Canvas.landscape(x: Int,y: Int,w: Int,h: Int,r: Int, shift: Float) {
        save()
        translate(x.toFloat(),y.toFloat())
        val bounds = RectF(0f,0f,w.toFloat(),h.toFloat())
        clipPath(Path().apply { addRoundRect(bounds,r.toFloat(),r.toFloat(),Path.Direction.CW) })
        // Keep the sun circular on a portrait display by cropping the horizon.
        val scale = maxOf(w/440f,h/250f)
        if (w < h) translate(w * .62f - 300f * scale,0f)
        scale(scale,scale)
        ink.shader = LinearGradient(0f,0f,120f,240f,intArrayOf(0xff475fec.toInt(),0xff48d5e1.toInt(),0xffb6f6d3.toInt()),null,Shader.TileMode.CLAMP)
        drawRect(0f,0f,440f,250f,ink)
        drawCircle(300f,98f,40f,color(0xffffedbc.toInt()))
        fun ridge(c:Int,start:Float, a: Float,b:Float, end:Float) {
            drawPath(Path().apply {
                moveTo(0f,start)
                cubicTo(170f,a,240f,b,440f,end)
                lineTo(440f,250f); lineTo(0f,250f); close()
            },color(c))
        }
        ridge(0xff569bd2.toInt(),158f,246f,38f+shift,130f)
        ridge(0xff2866bb.toInt(),112f,70f,257f,155f)
        ridge(0xff243e95.toInt(),210f,272f,128f+shift,146f)
        ridge(0xff132c60.toInt(),180f,145f,298f,198f)
        restore()
    }

    override fun onDraw(c: Canvas): Unit = with(c) {
        drawColor(0xff091528.toInt())
        val s = minOf(width/1280f,height/720f)
        save()
        translate((width-1280*s)/2,(height-720*s)/2)
        scale(s,s)
        ink.shader = RadialGradient(950f,296f,556f,0xff153b58.toInt(),0xff091528.toInt(),Shader.TileMode.CLAMP)
        drawRect(0f,0f,1280f,720f,ink)
        context.getDrawable(R.drawable.logo)?.apply { setBounds(71,44,127,100); draw(c) }
        label("BondCast",139,81,29,white,true)
        val status = when {
            busy -> "正在启动"
            address == null -> "网络未连接"
            mirrorStatus?.startsWith("A7 ") == true -> "镜像中断"
            mirrorStatus?.startsWith("A6 ") == true -> "解码失败"
            mirrorStatus != null -> "镜像连接"
            air && dlna -> "等待投屏"
            air || dlna -> "部分可用"
            else -> "启动失败"
        }
        val dot = if (air && dlna) mint else amber
        drawCircle(1068f,72f,6f,color(dot))
        label(status,1088,80,22,dot)
        label("投屏到客厅电视",82,207,47,white,true)
        val name = if (alternate) "BondCast TV" else "BondCast"
        label(if (address == null && !busy) "请连接家庭网络，再按确定键重试" else
            "连接同一局域网，在设备列表中选择 $name",84,261,23,muted)
        fun guide(y: Int, title: String, detail: String, ok: Boolean) {
            rect(85,y-18,4,58,2,if(ok) mint else muted)
            label(title,112,y,24,white,true)
            label(if (ok || busy) detail else "服务未就绪，按确定键重试",112,y+40,22,if(ok || busy) muted else amber)
        }
        val progress = mirrorStatus
        if (progress == null) {
            guide(347,"iPhone、iPad 和 Mac", "打开「屏幕镜像」，选择 $name",air)
            guide(463,"安卓手机与视频 App", "点击播放器中的「投屏」或 TV 图标",dlna)
        } else {
            label("屏幕镜像   /   " + progress.substringBefore(' '),84,371,26,mint,true)
            label(progress.substringAfter("  "),84,423,23,white)
            val hint = when {
                BuildConfig.FLAVOR == "legacy" && fullHd -> "按下键恢复 720p，或按确定键重试"
                mode.highResolution -> "按下键恢复 1080p，或按确定键重试"
                mode.highFrameRate -> "按上键降低帧率，或按确定键重试"
                else -> "按确定键可重置连接"
            }
            label(hint,84,482,21,muted)
        }
        rect(891,456,22,50,4,0xff839bb6.toInt())
        rect(830,501,144,7,3,0xffb7cbdc.toInt())
        rect(680,196,444,271,16,0xffb6cfe4.toInt())
        rect(682,198,440,267,14,0xff081528.toInt())
        landscape(691,207,422,244,8,0f)
        drawCircle(902f,458f,2f,color(mint))
        rect(1050,326,100,201,19,0xffd3e4ed.toInt())
        rect(1052,328,96,197,17,0xff081528.toInt())
        landscape(1057,333,86,187,13,12f)
        rect(1085,338,30,7,4,0xff081528.toInt())
        rect(1082,511,36,3,2,white)
        if (air && !busy && progress == null) {
            val detail = when (contact) {
                1 -> "N1  已收到网络连接"
                2 -> "N2  收到设备查询"
                3 -> "N3  收到配对请求"
                4 -> "N4  连接冲突，请按确定刷新"
                else -> "N0  等待设备连接"
            }
            label(detail,84,560,20,if (contact == 4) amber else muted)
            if (BuildConfig.FLAVOR == "legacy") {
                label("上键  1080p",480,560,20,if (fullHd) mint else muted,fullHd)
                label("下键  720p",620,560,20,if (!fullHd) mint else muted,!fullHd)
            } else {
                if (mode.highFrameRate) label("上键  120 帧（实验）",374,560,20,amber,true)
                else label("上键切换  ${mode.fps} 帧/秒",374,560,20,mint,true)
                val extra = if (mode.experimentalResolution) "（实验）" else ""
                label("下键切换  ${mode.resolution}$extra",568,560,20,if (mode.experimentalResolution) amber else mint,true)
            }
            label(if (alternate) "兼容模式   /   按右键返回标准模式" else
                "连接不上？按右键切换兼容模式",858,560,20,mint)
        }
        rect(84,588,1112,1,0,0x333f658c)
        label(address ?: "未获取局域网地址",84,648,21,muted)
        label("${mode.resolution}  /  v${BuildConfig.VERSION_NAME}",302,648,21,muted)
        rect(553,612,251,54,12,0xff15334a.toInt())
        label("左键  关于与开源许可",575,648,21,mint,true)
        label("确定键  刷新      返回键  退出",901,648,21,muted)
        restore()
    }
}
