package cz.skigroup.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.URL

/** Aktualizace přímo z vydání na GitHubu. */
object Update {
    val version = mutableStateOf(0)
    val message = mutableStateOf("")
    val show = mutableStateOf(false)
    private var url = ""
    private var busy = false

    private fun installed(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        .orEmpty().substringAfterLast('.').toIntOrNull() ?: 0

    fun check(c: Context, loud: Boolean = false) {
        val mine = installed(c)
        if (loud) message.value = "Hledám aktualizaci…"
        Thread {
            val found = runCatching {
                val r = JSONObject(URL("https://api.github.com/repos/Fojtik-Ondrej/skigroup/releases/latest").readText())
                r.getString("tag_name").substringAfterLast('.').toInt() to
                    r.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
            }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                if (found != null && found.first > mine) {
                    version.value = found.first; url = found.second; show.value = true; message.value = ""
                } else if (loud) message.value = if (found == null) "Nepodařilo se ověřit, zkontroluj internet." else "Máš nejnovější verzi."
            }
        }.start()
    }

    fun install(c: Context) {
        if (!c.packageManager.canRequestPackageInstalls()) {
            message.value = "Povol instalaci pro Skigroup a vrať se zpět, pak klepni znovu na Aktualizovat."
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
            return
        }
        if (busy) return
        busy = true
        message.value = "Stahuji…"
        val app = c.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val file = runCatching {
                val f = File(app.cacheDir, "share").apply { mkdirs() }.resolve("Skigroup.apk")
                URL(url).openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
                f
            }.getOrNull()
            main.post {
                busy = false
                if (file == null) message.value = "Stažení se nepovedlo, zkus to znovu."
                else {
                    message.value = ""
                    show.value = false
                    val uri = FileProvider.getUriForFile(c, "cz.skigroup.app.files", file)
                    c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            }
        }.start()
    }
}

@Composable
fun UpdateDialog() {
    if (!Update.show.value) return
    val c = LocalContext.current
    AlertDialog(
        onDismissRequest = { Update.show.value = false },
        title = { Text("Je dostupná nová verze") },
        text = { Text(Update.message.value.ifEmpty { "Skigroup 0.1.${Update.version.value}. Uložené dny i skupiny zůstanou." }) },
        confirmButton = { TextButton(onClick = { Update.install(c) }) { Text("Aktualizovat") } },
        dismissButton = { TextButton(onClick = { Update.show.value = false }) { Text("Později") } },
    )
}
