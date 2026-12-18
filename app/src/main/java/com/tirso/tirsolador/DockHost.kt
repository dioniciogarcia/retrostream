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


class DockHost : Activity(), DisplayManager.DisplayListener {
    private val dm by lazy { requireNotNull(getSystemService(DisplayManager::class.java)) }
    private val panel by lazy { DockPanel(this) }
    private var visible=false
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        dm.registerDisplayListener(this,null)
        detect(state==null)
    }
    private fun detect(auto:Boolean) {
        val tv=dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull {
            it.isValid && it.displayId!=Display.DEFAULT_DISPLAY && it.displayId!=windowManager.defaultDisplay.displayId &&
                it.flags and Display.FLAG_PRIVATE==0
        }
        panel.menu(tv)
        if(auto && tv!=null && getSharedPreferences("dock",MODE_PRIVATE).getBoolean("auto",false)) panel.launchTV()
    }
    override fun onDisplayAdded(id:Int) = detect(visible)
    override fun onDisplayRemoved(id:Int) = detect(false)
    override fun onDisplayChanged(id:Int) { if(panel.tv?.displayId!=id) detect(false) }
    override fun onStart() { super.onStart(); visible=true; panel.resume() }
    override fun onStop() { visible=false; panel.stop(); super.onStop() }
    override fun onDestroy() { dm.unregisterDisplayListener(this); panel.stop(); super.onDestroy() }
    override fun onBackPressed() { if(panel.preview) panel.menu() else super.onBackPressed() }
}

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

    fun launchTV() {
        val d=tv ?: return
        host.startActivity(Intent(host,PhoneActivity::class.java)
            .putExtra("dockDisplay",d.displayId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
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
                    release()
                    (content.parent as? ViewGroup)?.removeView(content)
                    host.setContentView(content)
                    content.requestLayout()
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
        if(prefs.getBoolean("black",true)) black() else dashboard()
        return true
    }
    fun resume() {
        visible=true
        output?.let { if(it.display.isValid) it.show() }
        if((active || preview) && !dark) { ui.removeCallbacks(tick); ui.post(tick); schedule() }
    }
    fun stop() {
        visible=false; test?.dismiss(); test=null
        output?.hide()
        ui.removeCallbacksAndMessages(null)
    }
    fun release() {
        val p=output; output=null
        p?.dismiss()
        ui.removeCallbacksAndMessages(null)
        if(launched) {
            launched=false; brightness(-1f)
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
            setPadding(dp(18),dp(44),dp(18),dp(44))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xff090b0e.toInt())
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
        background = GradientDrawable().apply { setColor(0xff171a20.toInt()); cornerRadius=dp(18).toFloat() }
        setPadding(dp(14),dp(10),dp(14),dp(10))
        parent.addView(this,LinearLayout.LayoutParams(if(weight) 0 else -1,-2,if(weight) 1f else 0f).apply {
            setMargins(dp(3),dp(6),dp(3),dp(6))
        })
    }
    private fun action(s:String, block:()->Unit) {
        body.addView(Button(this).apply {
            text=s; isAllCaps=false; setTextColor(Color.WHITE)
            backgroundTintList=android.content.res.ColorStateList.valueOf(0xff284269.toInt())
            setOnClickListener { block() }
        },-1,dp(58))
    }
    fun menu(display:Display?=tv) {
        tv=display; preview=false; ui.removeCallbacks(tick)
        page()
        label("RetroStream",29,Color.WHITE)
        label("DOCK 2   /   HDMI",13,0xff82b1ff.toInt())
        label(tv?.let { it.name + "   ·   " + it.mode.physicalWidth+" × "+it.mode.physicalHeight }
            ?: "Conecta el HDMI. Si Android solo duplica la pantalla, puedes jugar en modo normal.")
        if (tv != null) {
            action("Probar HDMI · 01 / 02") { testTV() }
            action("Abrir biblioteca en la TV") { launchTV() }
        }
        action("Abrir RetroStream en el teléfono") {
            startActivity(Intent(this,PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            host.finish()
        }
        action("Nintendo Switch  ·  Peanuts Native") { startActivity(Intent(this,PeanutsShelf::class.java)) }
        action("Vista previa del panel") { dashboard() }
        label("Pantalla del teléfono",20,Color.WHITE)
        fun toggle(key:String,title:String,initial:Boolean) {
            body.addView(Switch(this).apply {
                text=title; setTextColor(Color.WHITE); isChecked=prefs.getBoolean(key,initial)
                setPadding(0,dp(12),0,dp(12))
                setOnCheckedChangeListener { _,v -> prefs.edit().putBoolean(key,v).apply() }
            })
        }
        toggle("auto","Abrir en TV al conectar aquí",false)
        toggle("black","Pantalla negra al iniciar",true)
        val times=intArrayOf(5,15,30,60,0)
        val names=times.map { if(it==0) "Manual" else "$it s" }.toTypedArray()
        val index=times.indexOf(prefs.getInt("timeout",15)).coerceAtLeast(0)
        action("Ocultar panel   ·   "+names[index]) {
            AlertDialog.Builder(host).setTitle("Ocultar panel").setItems(names) { _,i ->
                prefs.edit().putInt("timeout",times[i]).apply(); menu()
            }.show()
        }
        label("La pantalla negra mantiene el teléfono activo. Toca para ver el panel.")
    }
    private fun schedule() {
        ui.removeCallbacks(hide)
        val seconds=prefs.getInt("timeout",15)
        if (launched && seconds>0 && !dark) ui.postDelayed(hide,seconds*1000L)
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
    private fun dashboard() {
        preview=!launched
        page()
        label("RetroStream",27,Color.WHITE)
        label(if(launched) "DOCK MODE" else "VISTA PREVIA",13,0xff4ade80.toInt())
        session=label("",18,Color.WHITE)
        val row=LinearLayout(this); body.addView(row)
        val left=panel(row,true); val right=panel(row,true)
        label("Batería",14,parent=left); power=label("",26,0xff4ade80.toInt(),left)
        label("Temp. batería",14,parent=right); thermal=label("",26,Color.WHITE,right)
        current=label("")
        label("Mandos conectados",20,Color.WHITE)
        pads=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }; body.addView(pads)
        signature="?"
        label("Sistema",20,Color.WHITE)
        memory=label("")
        action(if(launched) "Pantalla negra" else "Volver") {
            if(launched) black() else { ui.removeCallbacks(tick); menu() }
        }
        ui.removeCallbacks(tick); ui.post(tick); schedule()
    }
    private val tick = object: Runnable {
        override fun run() {
            if (dark || !visible) return
            val b=registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level=b?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
            val scale=b?.getIntExtra(BatteryManager.EXTRA_SCALE,0) ?: 0
            power.text=if (level>=0 && scale>0) "${level*100/scale}%" else "—"
            thermal.text=if (b?.hasExtra(BatteryManager.EXTRA_TEMPERATURE)==true)
                "${b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10f} °C" else "—"
            val amps=requireNotNull(getSystemService(BatteryManager::class.java)).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            val plugged=(b?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0)!=0
            current.text=(if(plugged) "Conectado" else "Sin cargador")+
                (if(amps==Int.MIN_VALUE) "" else "   ·   ${amps/1000} mA en batería")
            val elapsed=(SystemClock.elapsedRealtime()-started)/1000
            session.text=if(launched) game.ifEmpty { "Biblioteca" }+"   ·   "+android.text.format.DateUtils.formatElapsedTime(elapsed) else "Datos del teléfono"
            val m=ActivityManager.MemoryInfo()
            requireNotNull(getSystemService(ActivityManager::class.java)).getMemoryInfo(m)
            fun gb(n:Long)=String.format(Locale.getDefault(),"%.1f",n/1073741824.0)
            memory.text=(tv?.takeIf { it.isValid }?.mode?.let { "${it.physicalWidth} × ${it.physicalHeight}   ·   ${it.refreshRate.toInt()} Hz\n" } ?: "")+
                "RAM disponible   ${gb(m.availMem)} / ${gb(m.totalMem)} GB\nEspacio libre   ${gb(filesDir.usableSpace)} GB"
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
            card.addView(PadArt(this,model),dp(90),dp(65))
            val desc=LinearLayout(this); desc.orientation=LinearLayout.VERTICAL; desc.setPadding(dp(10),0,0,0)
            card.addView(desc)
            label(model,16,Color.WHITE,desc); label(status,14,0xff4ade80.toInt(),desc)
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

