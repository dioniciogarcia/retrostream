package com.tirso.tirsolador

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.*
import android.view.*
import android.widget.*
import java.util.Locale


/** Keep the activity on the phone. Only the content view goes into the HDMI window. */
internal class DockPanel(private val host:Activity) : ContextWrapper(host) {
    private val window get()=host.window
    private fun setContentView(v:View)=host.setContentView(v)
    private var output:Presentation?=null
    private var test:Presentation?=null
    var preview=false
    val active get()=output!=null
    val metrics get()=output?.context?.resources?.displayMetrics ?: resources.displayMetrics
    val displayId get()=output?.display?.displayId ?: -1
    private val prefs by lazy { getSharedPreferences("dock", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    var tv: Display? = null
    private var launched = false
    private var visible = false
    private var dark = false
    private var started = 0L
    private val hide = Runnable { if (visible && launched) black() }
    private lateinit var body: LinearLayout
    private lateinit var power: TextView
    private lateinit var thermal: TextView
    private lateinit var current: TextView
    private lateinit var session: TextView
    private lateinit var memory: TextView
    private lateinit var pads: LinearLayout
    private var signature = ""
    private var game = ""

    private val dm by lazy { requireNotNull(getSystemService(DisplayManager::class.java)) }
    private var libraryView:View?=null
    private var redraw:(()->Unit)?=null
    private var manualOff=false
    private var listening=false
    private var dialog:AlertDialog?=null
    private fun monitor()=dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull {
        it.isValid && it.displayId!=Display.DEFAULT_DISPLAY && it.displayId!=host.windowManager.defaultDisplay.displayId &&
            it.flags and Display.FLAG_PRIVATE==0
    }
    private val changes=object:DisplayManager.DisplayListener {
        override fun onDisplayAdded(id:Int) { if(monitor()?.displayId==id) { manualOff=false; connect() } }
        override fun onDisplayRemoved(id:Int) { manualOff=false }
        override fun onDisplayChanged(id:Int) {}
    }
    fun library(view:View,refresh:()->Unit) {
        libraryView=view; redraw=refresh
        val d=if(BuildConfig.PHONE && prefs.getBoolean("auto",true)) monitor() else null
        if(d==null || !mount(view,d.displayId)) { manualOff=d!=null; host.setContentView(view) }
    }
    private fun connect(force:Boolean=false) {
        val v=libraryView ?: return
        if(!BuildConfig.PHONE || !visible || active || preview || host.isFinishing || host.isDestroyed) return
        if(!force && (manualOff || !prefs.getBoolean("auto",true))) return
        val d=monitor() ?: return
        dialog?.dismiss()
        (v.parent as? ViewGroup)?.removeView(v)
        manualOff=!mount(v,d.displayId)
        if(manualOff) host.setContentView(v)
        redraw?.invoke()
    }
    private fun restore(v:View) {
        release()
        (v.parent as? ViewGroup)?.removeView(v)
        host.setContentView(v)
        v.requestLayout()
        redraw?.invoke()
    }
    fun closePreview():Boolean {
        if(!preview) return false
        preview=false; ui.removeCallbacks(tick)
        libraryView?.let { host.setContentView(it); redraw?.invoke() }
        return true
    }
    fun settings() {
        ui.removeCallbacks(hide)
        val options=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(22),dp(8),dp(22),dp(12))
        }
        fun toggle(key:String,name:String,initial:Boolean) {
            options.addView(Switch(host).apply {
                text=name; isChecked=prefs.getBoolean(key,initial)
                setPadding(0,dp(12),0,dp(12))
                setOnCheckedChangeListener { _,v -> prefs.edit().putBoolean(key,v).apply() }
            })
        }
        fun item(name:String,block:()->Unit) {
            options.addView(Button(host).apply {
                text=name; isAllCaps=false
                setOnClickListener { dialog?.dismiss(); block() }
            })
        }
        toggle("auto","Abrir en TV automáticamente",true)
        toggle("black","Iniciar con pantalla negra",false)
        val times=intArrayOf(5,15,30,60,0)
        val labels=times.map { if(it==0) "Manual" else "$it s" }.toTypedArray()
        val index=times.indexOf(prefs.getInt("timeout",15)).coerceAtLeast(0)
        item("Ocultar panel   ·   "+labels[index]) {
            ui.removeCallbacks(hide)
            AlertDialog.Builder(host).setTitle("Ocultar panel").setItems(labels) { _,i ->
                prefs.edit().putInt("timeout",times[i]).apply()
            }.setOnDismissListener { schedule() }.show()
        }
        if(libraryView!=null && !preview) {
            if(active) item("Volver al teléfono") { manualOff=true; restore(requireNotNull(libraryView)) }
            else {
                if(monitor()!=null) item("Abrir en TV") { manualOff=false; connect(true) }
                item("Vista previa del panel") { tv=monitor(); dashboard() }
                if(monitor()!=null) item("Probar HDMI · 01 / 02") { tv=monitor(); testTV() }
            }
        }
        dialog=AlertDialog.Builder(host).setTitle("RetroStream Dock")
            .setView(ScrollView(host).apply { addView(options) })
            .setPositiveButton("Listo") { _,_ -> if(!active && !preview) connect() }
            .setOnDismissListener { schedule() }.show()
    }
    private fun presentation(d:Display)=Presentation(host,d,android.R.style.Theme_Material_NoActionBar_Fullscreen).apply {
        window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun error(e:RuntimeException) {
        val msg="HDMI · "+e.javaClass.simpleName+"\n"+e.message.orEmpty().take(220)
        if(!host.isFinishing && !host.isDestroyed) AlertDialog.Builder(host).setTitle("Salida de video").setMessage(msg).setPositiveButton("OK",null).show()
    }
    private fun testTV() {
        val d=tv ?: return
        try {
            val p=presentation(d)
            p.setContentView(TextView(p.context).apply {
                gravity=Gravity.CENTER; setBackgroundColor(0xff092e3c.toInt()); setTextColor(0xff72efbe.toInt())
                textSize=36f; text="RetroStream\nTV  •  02"
            })
            p.show(); test=p
            AlertDialog.Builder(host).setTitle("Teléfono  •  01")
                .setMessage("La pantalla externa debe mostrar TV  •  02 sobre un fondo azul.")
                .setPositiveButton("Cerrar prueba",null).setOnDismissListener { p.dismiss(); test=null }.show()
        } catch(e:RuntimeException) { error(e) }
    }
    fun mount(content:View, id:Int, title:String=""):Boolean {
        if(id<0 || !BuildConfig.PHONE) return false
        val d=requireNotNull(getSystemService(DisplayManager::class.java))
            .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId==id && it.isValid && id!=host.windowManager.defaultDisplay.displayId } ?: return false
        var p:Presentation?=null
        try {
            val screen=presentation(d)
            p=screen
            screen.setContentView(content)
            screen.setOnDismissListener {
                if(output===screen && !host.isDestroyed && !host.isFinishing) {
                    restore(content)
                    Toast.makeText(host,"HDMI desconectado",Toast.LENGTH_SHORT).show()
                }
            }
            screen.show()
            output=screen
        } catch(e:RuntimeException) {
            p?.dismiss()
            (content.parent as? ViewGroup)?.removeView(content)
            ui.post { error(e) }
            return false
        }
        tv=d; game=title; launched=true; started=SystemClock.elapsedRealtime()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if(prefs.getBoolean("black",false)) black() else dashboard()
        return true
    }
    fun rotate() { if((active || preview) && !dark) dashboard() }
    fun resume() {
        visible=true
        if(libraryView!=null && BuildConfig.PHONE && !listening) {
            dm.registerDisplayListener(changes,ui); listening=true
            if(!active) connect()
        }
        output?.let { if(it.display.isValid) it.show() }
        if((active || preview) && !dark) { ui.removeCallbacks(tick); ui.post(tick); schedule() }
    }
    fun stop() {
        if(listening) { dm.unregisterDisplayListener(changes); listening=false }
        visible=false; test?.dismiss(); test=null
        output?.hide()
        ui.removeCallbacksAndMessages(null)
    }
    fun release() {
        dialog?.dismiss(); dialog=null
        val p=output; output=null
        p?.dismiss()
        ui.removeCallbacksAndMessages(null)
        if(launched) {
            launched=false; dark=false; brightness(-1f)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    private fun dp(v:Int) = (v * resources.displayMetrics.density).toInt()
    private fun brightness(value:Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }
    private fun page() {
        dark = false
        brightness(-1f)
        window.decorView.systemUiVisibility = 0
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(if(resources.configuration.orientation==2) 26 else 44),dp(16),dp(32))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xff0e1018.toInt())
            addView(body)
            setOnTouchListener { _, _ -> schedule(); false }
        })
    }
    private fun label(s:String,size:Int=15,color:Int=0xffacb5c4.toInt(),parent:LinearLayout=body) =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
            if (size >= 19) setTypeface(typeface,Typeface.BOLD)
            setPadding(0,dp(6),0,dp(6))
            parent.addView(this)
        }
    private fun panel(parent:LinearLayout=body, weight:Boolean=false) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(0xff1a1e2b.toInt()); cornerRadius=dp(14).toFloat() }
        setPadding(dp(14),dp(10),dp(14),dp(10))
        parent.addView(this,LinearLayout.LayoutParams(if(weight) 0 else -1,-2,if(weight) 1f else 0f).apply {
            setMargins(dp(3),dp(6),dp(3),dp(6))
        })
    }
    private fun schedule() {
        ui.removeCallbacks(hide)
        val seconds=prefs.getInt("timeout",15)
        if (launched && seconds>0 && !dark && dialog?.isShowing!=true) ui.postDelayed(hide,seconds*1000L)
    }
    private fun black() {
        dark=true
        ui.removeCallbacks(tick)
        ui.removeCallbacks(hide)
        brightness(0.01f)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        setContentView(View(this).apply {
            setBackgroundColor(Color.BLACK)
            contentDescription="Mostrar panel"
            setOnClickListener { dashboard() }
        })
    }
    private val ink=0xffe9ecf5.toInt()
    private val muted=0xffa3abc0.toInt()
    private lateinit var batteryBar:ProgressBar
    private fun eyebrow(parent:LinearLayout,s:String,c:Int=muted)=label(s,11,c,parent).apply {
        typeface=Typeface.MONOSPACE; letterSpacing=.08f
    }
    private fun chip(parent:LinearLayout,s:String,block:()->Unit) {
        val view=TextView(host).apply {
            text=s; textSize=14f; setTextColor(ink); gravity=Gravity.CENTER
            background=GradientDrawable().apply { setColor(0xff23293a.toInt());cornerRadius=dp(12).toFloat() }
            setOnClickListener { block() }; isFocusable=false
        }
        parent.addView(view,LinearLayout.LayoutParams(0,dp(46),1f).apply { setMargins(dp(3),dp(8),dp(3),0) })
    }
    private fun dashboard() {
        preview=!launched
        page()
        val wide=resources.configuration.screenWidthDp>=560 && resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val columns=LinearLayout(host).apply { orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        body.addView(columns,LinearLayout.LayoutParams(-1,-2))
        val hero=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(18),dp(16),dp(18),dp(16))
            minimumHeight=dp(if(wide) 255 else 158)
        }
        val platform=host.intent.getStringExtra("console")?.let { runCatching { Console.valueOf(it) }.getOrNull() }
        val accent=platform?.color ?: 0xffe60035.toInt()
        hero.background=GradientDrawable().apply { setColor(accent); cornerRadius=dp(18).toFloat() }
        val info=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL }
        if(wide) {
            columns.addView(hero,LinearLayout.LayoutParams(0,-1,.9f))
            columns.addView(info,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(14) })
        } else {
            columns.addView(hero,-1,-2)
            columns.addView(info,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        }
        eyebrow(hero,when {preview -> "VISTA PREVIA"; game.isNotEmpty() -> "JUGANDO  ·  "+platform?.title.orEmpty().uppercase(); else -> "RETROSTREAM  /  HDMI"},0xe6ffffff.toInt())
        label(game.ifEmpty { if(preview) "RetroStream" else "Biblioteca" },if(wide) 24 else 27,Color.WHITE,hero).apply {
            maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END
        }
        if(game.isNotEmpty() && platform!=null && wide) {
            val image=ImageView(host).apply { scaleType=ImageView.ScaleType.FIT_CENTER; rotation=5f; visibility=View.GONE }
            hero.addView(image,LinearLayout.LayoutParams(-1,dp(106)))
            val i=host.intent
            val entry=Game(i.getStringExtra("gameid") ?: game,game,platform,"",i.getStringExtra("cover") ?: game,0,0,0,0,i.getStringExtra("filename") ?: "",0)
            Thread {
                val bitmap=runCatching {
                    val art=Artwork(applicationContext)
                    try { art.cachedCover(entry)?.let { BitmapFactory.decodeFile(it.path,BitmapFactory.Options().apply { inSampleSize=2 }) } }
                    finally { art.close() }
                }.getOrNull()
                host.runOnUiThread { if(bitmap!=null && image.isAttachedToWindow) { image.setImageBitmap(bitmap); image.visibility=View.VISIBLE } }
            }.start()
        }
        hero.addView(View(host),LinearLayout.LayoutParams(-1,dp(6),1f))
        session=label("",15,Color.WHITE,hero).apply { typeface=Typeface.MONOSPACE }
        tv?.takeIf { it.isValid }?.let {
            label(it.name+"   ·   "+it.mode.physicalHeight+"p   "+it.mode.refreshRate.toInt()+" Hz",12,0xecffffff.toInt(),hero)
        }
        label("Panel",21,ink,info)
        val row=LinearLayout(host); info.addView(row,-1,-2)
        val left=panel(row,true); val right=panel(row,true)
        eyebrow(left,"BATERÍA"); power=label("",24,ink,left)
        batteryBar=ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=100; progressTintList=android.content.res.ColorStateList.valueOf(0xff62e9ab.toInt())
        }
        left.addView(batteryBar,-1,dp(6))
        eyebrow(right,"TEMP. BATERÍA"); thermal=label("",24,ink,right)
        current=label("",13,muted,info)
        eyebrow(info,"MANDOS")
        pads=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL }; info.addView(pads,-1,-2)
        signature="?"
        val controls=LinearLayout(host); info.addView(controls,-1,-2)
        if(launched) {
            chip(controls,"Pantalla negra") { black() }
            chip(controls,"Ajustes") { settings() }
        } else chip(controls,"Volver") { closePreview() }
        memory=label("",12,muted,info)
        ui.removeCallbacks(tick); ui.post(tick); schedule()
    }
    private val tick = object: Runnable {
        override fun run() {
            if (dark || !visible) return
            val b=registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level=b?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
            val scale=b?.getIntExtra(BatteryManager.EXTRA_SCALE,0) ?: 0
            power.text=if (level>=0 && scale>0) "${level*100/scale}%" else "—"
            batteryBar.progress=if(level>=0 && scale>0) level*100/scale else 0
            thermal.text=if (b?.hasExtra(BatteryManager.EXTRA_TEMPERATURE)==true)
                "${b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10f} °C" else "—"
            val amps=requireNotNull(getSystemService(BatteryManager::class.java)).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            val plugged=(b?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0)!=0
            current.text=(if(plugged) "Conectado" else "Sin cargador")+
                (if(amps==Int.MIN_VALUE) "" else "   ·   ${amps/1000} mA en batería")
            val elapsed=(SystemClock.elapsedRealtime()-started)/1000
            session.text=if(launched) "Sesión   "+android.text.format.DateUtils.formatElapsedTime(elapsed) else "Datos en vivo"
            val m=ActivityManager.MemoryInfo()
            requireNotNull(getSystemService(ActivityManager::class.java)).getMemoryInfo(m)
            fun gb(n:Long)=String.format(Locale.getDefault(),"%.1f",n/1073741824.0)
            memory.text="RAM libre   ${gb(m.availMem)} GB    ·    Espacio libre   ${gb(filesDir.usableSpace)} GB"
            controllers()
            ui.postDelayed(this,2000)
        }
    }
    private fun controllers() {
        val list=InputDevice.getDeviceIds().asList().mapNotNull { InputDevice.getDevice(it) }.filter {
            !it.isVirtual && (it.supportsSource(InputDevice.SOURCE_GAMEPAD) || it.supportsSource(InputDevice.SOURCE_JOYSTICK))
        }
        val profiles=ControllerProfiles(this)
        val data=list.map { d ->
            val battery=if(Build.VERSION.SDK_INT>=31) runCatching {
                d.batteryState.takeIf { it.isPresent && it.capacity > 0f && it.capacity <= 1f }?.let { "   ·   ${(it.capacity*100).toInt()}%" }
            }.getOrNull() else null
            val player=profiles.player(d)
            ControllerProfiles.model(d) to ((if(player>=0) "Jugador ${player+1}" else "Conectado")+battery.orEmpty())
        }
        if (signature==data.toString()) return
        signature=data.toString(); pads.removeAllViews()
        if(data.isEmpty()) label("Sin mandos detectados",parent=pads)
        for ((model,status) in data) {
            val card=panel(pads); card.orientation=LinearLayout.HORIZONTAL; card.gravity=Gravity.CENTER_VERTICAL
            card.addView(PadArt(this,model),dp(80),dp(58))
            val desc=LinearLayout(this); desc.orientation=LinearLayout.VERTICAL; desc.setPadding(dp(10),0,0,0)
            card.addView(desc)
            label(model,15,ink,desc); label(status,12,0xff4ade80.toInt(),desc)
        }
    }
}
// Original lightweight vector illustrations. No network images or device permissions.
private class PadArt(c:Context, private val model:String): View(c) {
    override fun onDraw(canvas:Canvas) {
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.scale(width/120f,height/86f)
        val mint=model.contains("2C",true)
        val sony=model.contains("Dual",true)
        val pro=model.contains("Switch",true)
        val ink=0xff17191e.toInt()
        fun dot(x:Float,y:Float,r:Float,c:Int) { p.color=c; canvas.drawCircle(x,y,r,p) }
        val shell=Path().apply {
            moveTo(3f,68f); cubicTo(6f,36f,10f,7f,29f,7f)
            lineTo(91f,7f); cubicTo(110f,7f,114f,36f,117f,68f)
            cubicTo(118f,86f,104f,86f,91f,65f)
            lineTo(83f,57f); lineTo(37f,57f); lineTo(29f,65f)
            cubicTo(16f,86f,2f,86f,3f,68f)
        }
        p.color=when { mint -> 0xff99e3c8.toInt(); sony -> 0xffededf4.toInt()
            pro -> 0xff545961.toInt(); else -> 0xff8295b4.toInt() }
        canvas.drawPath(shell,p)
        if(sony) { p.color=ink; canvas.drawRoundRect(39f,12f,81f,32f,6f,6f,p) }
        if(pro) { p.color=0xff303339.toInt(); canvas.drawRoundRect(14f,9f,106f,55f,20f,20f,p) }
        fun stick(x:Float,y:Float) {
            dot(x,y,11f,ink); dot(x,y,8f,if(mint) 0xff48aa94.toInt() else 0xff656970.toInt())
            dot(x,y,6f,if(mint) 0xff67cdb4.toInt() else 0xff383b40.toInt())
        }
        stick(if(sony) 43f else 28f,if(sony) 46f else 26f); stick(77f,46f)
        val x=if(sony) 25f else 45f; val y=if(sony) 28f else 45f
        p.color=ink
        canvas.drawRoundRect(x-3,y-10,x+3,y+10,2f,2f,p)
        canvas.drawRoundRect(x-10,y-3,x+10,y+3,2f,2f,p)
        for(i in 0..3) {
            val bx=floatArrayOf(94f,103f,94f,85f)[i]
            val by=floatArrayOf(18f,27f,36f,27f)[i]
            dot(bx,by,4.5f,if(mint) 0xff994556.toInt() else ink)
            dot(bx,by,2f,if(mint) 0xffffab90.toInt() else 0xffaab2be.toInt())
        }
        dot(60f,35f,3f,ink)
    }
}

