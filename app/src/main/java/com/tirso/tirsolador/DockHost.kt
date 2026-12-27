package com.tirso.tirsolador

import android.app.*
import android.content.*
import android.content.pm.ActivityInfo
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
    private var switchSurface: SurfaceView? = null
    private var mountedContent: View? = null
    private var handheldOrientation: Int? = null
    private var lastSurfaceSize = ""
    private var listening=false
    private var dialog:AlertDialog?=null
    private fun monitor()=dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull {
        it.isValid && it.displayId!=Display.DEFAULT_DISPLAY && it.displayId!=host.windowManager.defaultDisplay.displayId &&
            it.flags and Display.FLAG_PRIVATE==0
    }
    fun hasMonitor() = monitor()!=null
    fun sendToTV() {
        if(monitor()==null) { Toast.makeText(host,"HDMI no disponible",Toast.LENGTH_SHORT).show(); return }
        manualOff=false; connect(true)
    }
    fun switchVideo(surface:SurfaceView) { switchSurface=surface }
    private fun fitSwitchVideo(d:Display?) {
        val surface=switchSurface ?: return
        if(d==null) {
            if(lastSurfaceSize!="") surface.holder.setSizeFromLayout()
            lastSurfaceSize=""
            return
        }
        val maxW=if(prefs.getBoolean("switch_hd_720",true)) 1280 else 1920
        val maxH=if(prefs.getBoolean("switch_hd_720",true)) 720 else 1080
        val w=d.mode.physicalWidth.coerceAtLeast(1)
        val h=d.mode.physicalHeight.coerceAtLeast(1)
        val scale=minOf(1.0,maxW.toDouble()/w,maxH.toDouble()/h)
        val fw=(w*scale).toInt().coerceAtLeast(1)
        val fh=(h*scale).toInt().coerceAtLeast(1)
        val size="${fw}×${fh}"
        if(lastSurfaceSize==size) return
        surface.holder.setFixedSize(fw,fh)
        lastSurfaceSize=size
        android.util.Log.i("RetroStreamDock","Switch HDMI buffer $size, display ${d.name} ${w}×${h}")
    }
    private val changes=object:DisplayManager.DisplayListener {
        override fun onDisplayAdded(id:Int) { if(monitor()?.displayId==id) { manualOff=false; connect() } }
        override fun onDisplayRemoved(id:Int) { manualOff=false }
        override fun onDisplayChanged(id:Int) {}
    }
    fun library(view:View,refresh:()->Unit) {
        libraryView=view; redraw=refresh
        host.setContentView(view)
    }
    private fun connect(force:Boolean=false) {
        if(libraryView==null || !BuildConfig.PHONE || !visible || preview || host.isFinishing || host.isDestroyed) return
        if(!force && (manualOff || !prefs.getBoolean("auto",true))) return
        val d=monitor() ?: return
        dialog?.dismiss()
        manualOff=true
        runCatching { host.startActivity(Intent(host,MainActivity::class.java).putExtra("dockTV",d.displayId)) }.onFailure { manualOff=false; Toast.makeText(host,"HDMI no disponible",Toast.LENGTH_SHORT).show() }
    }
    private fun restore(v:View) {
        if(host is MainActivity) { host.finish(); return }
        release()
        fitSwitchVideo(null)
        (v.parent as? ViewGroup)?.removeView(v)
        host.setContentView(v)
        if(switchSurface!=null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        v.requestLayout()
        redraw?.invoke()
    }
    fun closePreview():Boolean {
        if(!preview) return false
        preview=false; ui.removeCallbacks(tick)
        libraryView?.let { host.setContentView(it); redraw?.invoke() }
        return true
    }
    private val diagnostics by lazy { DockPower(host) }
    private var measuring=false
    private fun energy() {
        ui.removeCallbacks(hide)
        measuring=true
        diagnostics.open(active) {
            measuring=false
            if(visible && active) schedule()
        }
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
        item("Energía y bypass") { energy() }
        toggle("auto","Abrir en TV automáticamente",true)
        toggle("black","Iniciar con pantalla negra",false)
        toggle("switch_hd_720","Switch HDMI · salida ligera 720p (próximo inicio)",true)
        val times=intArrayOf(5,15,30,60,0)
        val labels=times.map { if(it==0) "Manual" else "$it s" }.toTypedArray()
        val index=times.indexOf(prefs.getInt("timeout",15)).coerceAtLeast(0)
        item("Ocultar panel   ·   "+labels[index]) {
            ui.removeCallbacks(hide)
            AlertDialog.Builder(host).setTitle("Ocultar panel").setItems(labels) { _,i ->
                prefs.edit().putInt("timeout",times[i]).apply()
            }.setOnDismissListener { schedule() }.show()
        }
        if(host is MainActivity && active) item("Volver al teléfono") { host.finish() }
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
    fun mount(content:View, id:Int, title:String=""):Boolean = mount(content,id,title,true)
    fun mount(content:View, id:Int, title:String, showError:Boolean):Boolean {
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
            fitSwitchVideo(d)
            if(switchSurface!=null && Build.VERSION.SDK_INT>=30) screen.window?.setPreferMinimalPostProcessing(true)
            screen.show()
            output=screen
            mountedContent=content
        } catch(e:RuntimeException) {
            p?.dismiss()
            (content.parent as? ViewGroup)?.removeView(content)
            fitSwitchVideo(null)
            if(showError) ui.post { error(e) }
            else android.util.Log.w("RetroStreamDock","Automatic HDMI reconnect could not mount",e)
            return false
        }
        tv=d; if(started==0L || game!=title) started=SystemClock.elapsedRealtime(); game=title; launched=true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyPhoneDashboardOrientation()
        if(prefs.getBoolean("black",false)) black() else dashboard()
        return true
    }
    // A Presentation owns the HDMI window; the Activity owns only the phone panel.
    // Respect Android's rotation lock and use the existing portrait/landscape layouts.
    private fun applyPhoneDashboardOrientation() {
        if(!active) return
        if(handheldOrientation==null) handheldOrientation=host.requestedOrientation
        if(host.requestedOrientation!=ActivityInfo.SCREEN_ORIENTATION_FULL_USER)
            host.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    }
    private fun restoreHandheldOrientation() {
        val previous=handheldOrientation ?: return
        handheldOrientation=null
        if(!host.isFinishing && !host.isDestroyed && host.requestedOrientation!=previous)
            host.requestedOrientation=previous
    }
    fun rotate() { if((active || preview) && !dark) dashboard() }
    fun resume() {
        visible=true
        if(libraryView!=null && BuildConfig.PHONE && !listening) {
            if(monitor()==null) manualOff=false
            dm.registerDisplayListener(changes,ui); listening=true
            if(!active) connect()
        }
        output?.let { p ->
            if(!p.display.isValid) mountedContent?.let { restore(it) }
            else try { p.show(); fitSwitchVideo(p.display); applyPhoneDashboardOrientation() }
            catch(e:RuntimeException) { mountedContent?.let { restore(it) }; if(!host.isFinishing) error(e) }
        }
        if((active || preview) && !dark) { ui.removeCallbacks(tick); ui.post(tick); schedule() }
    }
    fun stop() {
        diagnostics.close()
        if(listening) { dm.unregisterDisplayListener(changes); listening=false }
        visible=false; test?.dismiss(); test=null
        output?.hide()
        ui.removeCallbacksAndMessages(null)
    }
    fun release() {
        diagnostics.close()
        dialog?.dismiss(); dialog=null
        val p=output; output=null; mountedContent=null
        p?.dismiss()
        restoreHandheldOrientation()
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
        if (!measuring && launched && seconds>0 && !dark && dialog?.isShowing!=true) ui.postDelayed(hide,seconds*1000L)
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
        if(game.isNotEmpty() && platform!=null && wide && (switchSurface==null || host.intent.hasExtra("gameid"))) {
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
            if(lastSurfaceSize.isNotEmpty()) label("Switch HDMI · $lastSurfaceSize",12,0xecffffff.toInt(),hero)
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
            chip(controls,"Energía") { energy() }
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
            val temp=b?.takeIf { it.hasExtra(BatteryManager.EXTRA_TEMPERATURE) }?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)
            thermal.text=if(temp!=null) "${temp/10f} °C" else "—"
            thermal.setTextColor(when {temp!=null && temp>=430 -> 0xffffa45b.toInt(); else -> ink})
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
            ControllerPhotos.get(this,model)?.let { photo ->
                val frame=FrameLayout(host).apply {
                    clipToOutline=true
                    background=GradientDrawable().apply {
                        cornerRadius=dp(10).toFloat()
                        setColor(if(model=="Nintendo Switch Pro") Color.WHITE else Color.TRANSPARENT)
                    }
                }
                frame.addView(ImageView(host).apply {
                    setImageBitmap(photo); contentDescription=model
                    scaleType=ImageView.ScaleType.FIT_CENTER
                },FrameLayout.LayoutParams(-1,-1))
                card.addView(frame,dp(104),dp(64))
            }
            val desc=LinearLayout(this); desc.orientation=LinearLayout.VERTICAL; desc.setPadding(dp(10),0,0,0)
            card.addView(desc)
            label(model,15,ink,desc); label(status,12,0xff4ade80.toInt(),desc)
        }
    }
}

/** Offline manufacturer PNGs. The Ultimate 2C file is a three-view product strip. */
private object ControllerPhotos {
    private val cache=mutableMapOf<String,Bitmap>()
    fun get(context:Context,model:String):Bitmap? {
        val name=when(model) {
            "8BitDo Ultimate 2C" -> "ultimate2c"
            "Nintendo Switch Pro" -> "switchpro"
            "DualSense" -> "dualsense"
            "DualSense Edge" -> "edge2"
            "DualShock 4" -> "dualshock"
            else -> return null
        }
        return cache[name] ?: runCatching {
            val image=context.assets.open("controllers/$name.png").use { stream ->
                requireNotNull(BitmapFactory.decodeStream(stream,null,BitmapFactory.Options().apply {
                    if(name=="switchpro") inSampleSize=2
                }))
            }
            val front=if(name=="ultimate2c") Bitmap.createBitmap(image,image.width/3,0,image.width/3,image.height) else image
            cache[name]=front
            front
        }.getOrNull()
    }
}

/** Public bridge for the embedded engine, compiled separately as an AAR. */
class SwitchDockBridge(private val host:Activity) {
    private val panel=DockPanel(host)
    fun active()=panel.active
    fun mount(root:View,surface:SurfaceView,id:Int,title:String):Boolean = mountInternal(root,surface,id,title,true)
    fun mountAutomatic(root:View,surface:SurfaceView,id:Int,title:String):Boolean = mountInternal(root,surface,id,title,false)
    private fun mountInternal(root:View,surface:SurfaceView,id:Int,title:String,showError:Boolean):Boolean {
        if(panel.active) return panel.displayId==id
        panel.switchVideo(surface)
        (root.parent as? ViewGroup)?.removeView(root)
        if(panel.mount(root,id,title,showError)) return true
        (root.parent as? ViewGroup)?.removeView(root)
        host.setContentView(root)
        host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        return false
    }
    fun resume()=panel.resume()
    fun stop()=panel.stop()
    fun release()=panel.release()
    fun rotate()=panel.rotate()
}
