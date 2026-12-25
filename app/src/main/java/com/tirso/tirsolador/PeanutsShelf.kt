package com.tirso.tirsolador

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.widget.*

/** Read only the names in a user-selected Peanuts Frontend folder. */
class PeanutsShelf : Activity() {
    private val prefs by lazy { getSharedPreferences("dock", MODE_PRIVATE) }
    private lateinit var games: LinearLayout
    private lateinit var message: TextView
    private var generation = 0
    companion object {
        private val entry = Regex("""^(.+) \[([A-Fa-f0-9]{16})\]\.nutshell$""", RegexOption.IGNORE_CASE)
        @JvmStatic fun readFolder(contentResolver:android.content.ContentResolver,uri:Uri):Map<String,String> {
                val children=DocumentsContract.buildChildDocumentsUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri))
                val names=linkedMapOf<String,String>()
                val cols=arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                requireNotNull(contentResolver.query(children,cols,null,null,null)).use { cursor ->
                    while(cursor.moveToNext()) {
                        val match=entry.matchEntire(cursor.getString(0) ?: continue) ?: continue
                        names[match.groupValues[2].uppercase()]=match.groupValues[1]
                    }
                }
                return names.entries.sortedBy { it.value.lowercase() }.associate { it.key to it.value }

        }
        @JvmStatic fun integratedGames(context:android.content.Context):Map<String,String> {
            val bridge=Class.forName("dev.peanuts.app.RetroMigrationBridge")
            @Suppress("UNCHECKED_CAST")
            val map=bridge.getMethod("catalog",android.content.Context::class.java).invoke(null,context) as Map<String,String>
            return map.entries.sortedBy { it.value.lowercase() }.associate { it.key to it.value }
        }
        // No engine launcher task: management opens over its existing RetroStream page.
        private fun openPanel(host: Activity, configure: Intent.() -> Unit) {
            val i=Intent().setClassName(host.packageName,"dev.peanuts.app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).apply(configure)
            runCatching { host.startActivity(i); host.overridePendingTransition(0,0) }
                .onFailure { Toast.makeText(host,"No se pudo abrir la herramienta de Switch",Toast.LENGTH_LONG).show() }
        }
        @JvmStatic fun openAdd(host: Activity) = openPanel(host) { putExtra("retrostream_add", true) }
        @JvmStatic fun openBuilds(host: Activity) = openPanel(host) { putExtra("retrostream_builds", true) }
        @JvmStatic fun openKits(host: Activity) = openPanel(host) { putExtra("retrostream_kits", true) }
        @JvmStatic fun openSettingsSection(host: Activity, section: String) = openPanel(host) { putExtra("retrostream_settings",true); putExtra("retrostream_section", section) }
        @JvmStatic fun openMigration(host:Activity) {
            openPanel(host) { putExtra("retrostream_migrate",true) }
        }
        @JvmStatic fun openEngine(host:Activity) {
            openAdd(host)
        }
        @JvmStatic fun openSettings(host: Activity) {
            openPanel(host) { putExtra("retrostream_settings",true) }
        }
        // Reflection keeps the TV/non-embedded variants buildable without the engine AAR.
        @JvmStatic fun performanceLabel(host: Activity, id: String): String = runCatching {
            Class.forName("dev.peanuts.app.RetroPerformance")
                .getMethod("label", android.content.Context::class.java, String::class.java)
                .invoke(null,host,id) as String
        }.getOrDefault(if(T.english()) "Current" else "Actual")
        @JvmStatic fun openPerformance(host: Activity,id: String,name: String,changed: Runnable? = null) {
            if (!Regex("[0-9A-Fa-f]{16}").matches(id)) return
            runCatching {
                Class.forName("dev.peanuts.app.RetroPerformance")
                    .getMethod("picker", Activity::class.java,String::class.java,String::class.java,Runnable::class.java)
                    .invoke(null,host,id,name,changed)
            }.onFailure { Toast.makeText(host,if(T.english()) "Performance profiles unavailable" else "Perfiles de rendimiento no disponibles",Toast.LENGTH_SHORT).show() }
        }
        @JvmStatic fun openGameSettings(host: Activity,id:String) {
            if(!Regex("[0-9A-Fa-f]{16}").matches(id)) return
            openPanel(host) { putExtra("retrostream_game",id) }
        }
        @JvmStatic fun launch(host:Activity,id:String):Boolean = launch(host,id,-1)
        @JvmStatic fun launch(host:Activity,id:String,display:Int):Boolean {
            if(!Regex("[0-9A-Fa-f]{16}").matches(id)) return false
            val pkg=host.packageName
            val i=Intent(Intent.ACTION_VIEW).setClassName(pkg,"dev.peanuts.app.FrontendLaunch").putExtra("title_id",id).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            if(display>=0) i.putExtra("rs_dock_display",display).putExtra("console","SWITCH")
            return runCatching { host.startActivity(i); host.overridePendingTransition(0,0) }.onFailure {
                Toast.makeText(host,"No se pudo abrir el motor integrado.",Toast.LENGTH_LONG).show()
            }.isSuccess
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val col=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(48,100,48,100)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(9,11,14)); addView(col)
        })
        col.addView(TextView(this).apply {
            text="Nintendo Switch"; textSize=26f; setTextColor(Color.WHITE)
        })
        message=TextView(this).apply {
            setTextColor(Color.LTGRAY); textSize=16f; setPadding(0,18,0,18)
        }
        col.addView(message)
        col.addView(button("Preparar y gestionar juegos") { openEngine(this) })
        col.addView(button("Ajustes de Switch") { openSettings(this) })
        col.addView(button("Kits de compilación") { openKits(this) })
        col.addView(button("Importar juegos y partidas") { openMigration(this) })
        col.addView(button("Elegir carpeta Frontend") {
            val i=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            runCatching { startActivityForResult(i, 61) }.onFailure { message.text="Selector de carpetas no disponible." }
        })
        col.addView(button("Actualizar lista") { scan() })
        games=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        col.addView(games)
    }
    private fun button(name:String,action:()->Unit)=Button(this).apply {
        text=name; isAllCaps=false; setTextColor(Color.WHITE)
        backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(38,55,79))
        setOnClickListener { action() }
    }
    override fun onActivityResult(request:Int,result:Int,data:Intent?) {
        super.onActivityResult(request,result,data)
        if(request!=61 || result!=RESULT_OK) return
        val uri=data?.data ?: return
        val flags=Intent.FLAG_GRANT_READ_URI_PERMISSION
        try {
            contentResolver.takePersistableUriPermission(uri,flags)
            prefs.edit().putString("peanutsTree",uri.toString()).apply()
        } catch(e:SecurityException) {
            Toast.makeText(this,"No se pudo conservar el acceso. Elige otra carpeta.",Toast.LENGTH_LONG).show()
        }
    }
    override fun onResume() { super.onResume(); scan() }
    private fun scan() {
        val task=++generation
        games.removeAllViews()
        val uri=prefs.getString("peanutsTree",null)?.let { Uri.parse(it) }
        message.text="Leyendo juegos…"
        Thread {
            val result=runCatching {
                val games=integratedGames(this).toMutableMap()
                if(uri!=null) runCatching { readFolder(contentResolver,uri) }.getOrNull()?.forEach { (id,name) -> games.putIfAbsent(id,name) }
                games.entries.toList()
            }
            runOnUiThread {
                if(task!=generation || isFinishing || isDestroyed) return@runOnUiThread
                val rows=result.getOrNull()
                message.text=when {
                    rows==null -> "No se pudo leer la biblioteca del motor."
                    rows.isEmpty() -> "No hay juegos preparados. Prepara tus juegos o importa tus compilaciones."
                    else -> "Juegos disponibles · "+rows.size
                }
                rows?.forEach { (id,title) -> games.addView(button(title) {
                    openGameSettings(this,id)
                }) }
            }
        }.start()
    }
}
