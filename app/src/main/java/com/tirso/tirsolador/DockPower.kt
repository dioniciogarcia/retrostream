package com.tirso.tirsolador

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.os.*
import android.provider.Settings
import android.widget.*
import java.util.Locale

/** A user-started measurement of battery current. Does not write device settings. */
internal class DockPower(private val host:Activity) {
    private val handler=Handler(Looper.getMainLooper())
    private val prefs=host.getSharedPreferences("dock.power",Context.MODE_PRIVATE)
    private val battery=requireNotNull(host.getSystemService(BatteryManager::class.java))
    private var dialog:AlertDialog?=null
    private val chargers=arrayOf("Samsung 25 W","Dell 65 W","Nexode 160 W","Otro")
    private val paths=arrayOf("Directo","Hub HDMI")
    private var started=0L
    private var source=0
    private var currentSlot=""
    private var startLevel=""
    private val values=mutableListOf<Int>()
    private var result=""
    private fun flag():String {
        if(!Build.MANUFACTURER.equals("samsung",true)) return "No aplica"
        return when(runCatching { Settings.System.getString(host.contentResolver,"pass_through") }.getOrNull()) {
            "1" -> "Activado en el sistema"
            "0" -> "Desactivado en el sistema"
            else -> "Sin lectura"
        }
    }
    fun close() { dialog?.dismiss(); handler.removeCallbacksAndMessages(null); dialog=null }
    fun open(docked:Boolean,done:()->Unit) {
        close()
        val dp=host.resources.displayMetrics.density
        val col=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL
            setPadding((20*dp).toInt(),0,(20*dp).toInt(),(14*dp).toInt()) }
        fun line():TextView=TextView(host).apply {
            textSize=15f; setPadding(0,(9*dp).toInt(),0,(9*dp).toInt())
            col.addView(this)
        }
        fun selector(items:Array<String>,index:Int):Spinner=Spinner(host).apply {
            adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,items)
            setSelection(index); col.addView(this,-1,(48*dp).toInt())
        }
        val live=line()
        line().text="Selecciona la fuente que conectaste. Mantén la misma carga de trabajo durante un minuto."
        val charger=selector(chargers,prefs.getInt("last",0).coerceIn(0,chargers.lastIndex))
        val route=selector(paths,if(docked) 1 else 0)
        val action=Button(host).apply { isAllCaps=false; col.addView(this,-1,-2) }
        val progress=line()
        val history=line()
        line().text="La corriente positiva indica que entra energía a la batería. Una lectura cercana a cero no confirma bypass. Android no verifica aquí PPS ni la potencia del cargador."
        Button(host).apply {
            text="Borrar mediciones locales"; isAllCaps=false
            setOnClickListener { prefs.edit().clear().apply(); history.text=""; result="" }
            col.addView(this)
        }
        started=0; result=""
        fun finish(reason:String) {
            started=0; result=reason; charger.isEnabled=true; route.isEnabled=true
        }
        fun reading()=host.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun level(i:Intent?) :String {
            val l=i?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
            val s=i?.getIntExtra(BatteryManager.EXTRA_SCALE,0) ?: 0
            return if(l>=0 && s>0) "${l*100/s}%" else "—"
        }
        val update=object:Runnable {
            override fun run() {
                if(dialog?.isShowing!=true) return
                val i=reading()
                val plug=i?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0
                val ma=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                    .takeIf { it!=Int.MIN_VALUE }?.div(1000)
                val temp=if(i?.hasExtra(BatteryManager.EXTRA_TEMPERATURE)==true) "${i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10f} °C" else "—"
                val status=when(i?.getIntExtra(BatteryManager.EXTRA_STATUS,0)) {
                    BatteryManager.BATTERY_STATUS_CHARGING -> "Cargando"
                    BatteryManager.BATTERY_STATUS_FULL -> "Completa"
                    BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Sin cargar"
                    BatteryManager.BATTERY_STATUS_DISCHARGING -> "Descargando"
                    else -> "Estado desconocido"
                }
                val wired=plug and (BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB)!=0
                live.text="${level(i)}   ·   $temp   ·   $status\nBatería   ${ma?.let { "$it mA" } ?: "Sin lectura"}\nAjuste Samsung   ·   ${flag()}"
                if(started!=0L) {
                    val elapsed=(SystemClock.elapsedRealtime()-started)/1000
                    if(!wired || plug!=source) finish("Cambió la alimentación. Repite la prueba.")
                    else {
                        if(ma!=null) values.add(ma)
                        result="Medición   ${elapsed.coerceAtMost(60)} / 60 s   ·   ${values.size} lecturas"
                        if(elapsed>=60) {
                            if(values.size<20) finish("Lecturas insuficientes. Prueba de nuevo.")
                            else {
                                val summary="${values.average().toInt()} mA de media  ·  $startLevel → ${level(i)}  ·  $temp"
                                prefs.edit().putString(currentSlot,summary).apply()
                                finish("Guardado   ·   $summary")
                            }
                        }
                    }
                }
                action.isEnabled=started!=0L || (wired && ma!=null)
                action.text=when {
                    started!=0L -> "Cancelar prueba"
                    !wired -> "Conecta un cargador por cable"
                    ma==null -> "Corriente no disponible"
                    else -> "Medir durante 60 s"
                }
                progress.text=result
                val rows=chargers.flatMap { c -> paths.mapNotNull { p ->
                    val key="$c · $p"
                    prefs.getString(key,null)?.let { "$key\n$it" }
                } }
                history.text=if(rows.isEmpty()) "" else "Última medición por conexión\n\n"+rows.joinToString("\n\n")
                handler.postDelayed(this,2000)
            }
        }
        action.setOnClickListener {
            if(started!=0L) finish("Prueba cancelada")
            else {
                source=reading()?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0
                startLevel=level(reading())
                currentSlot="${charger.selectedItem} · ${route.selectedItem}"
                prefs.edit().putInt("last",charger.selectedItemPosition).apply()
                charger.isEnabled=false; route.isEnabled=false
                values.clear(); started=SystemClock.elapsedRealtime()
            }
            handler.removeCallbacks(update); update.run()
        }
        dialog=AlertDialog.Builder(host).setTitle("Energía y bypass")
            .setView(ScrollView(host).apply { addView(col) })
            .setNegativeButton("Cerrar",null)
            .setOnDismissListener { handler.removeCallbacks(update); started=0; done() }.show()
        update.run()
    }
}
