package cz.skigroup.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    val busy = mutableStateOf(false)
    /** Stažené a celkové bajty. */
    val done = mutableStateOf(0L)
    val total = mutableStateOf(0L)
    private var size = 0L

    private fun installed(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        .orEmpty().substringAfterLast('.').toIntOrNull() ?: 0

    fun check(c: Context, loud: Boolean = false) {
        val mine = installed(c)
        if (loud) message.value = "Hledám aktualizaci…"
        Thread {
            val found = runCatching {
                val r = JSONObject(URL("https://api.github.com/repos/Fojtik-Ondrej/skigroup/releases/latest").readText())
                val asset = r.getJSONArray("assets").getJSONObject(0)
                Triple(r.getString("tag_name").substringAfterLast('.').toInt(), asset.getString("browser_download_url"), asset.optLong("size"))
            }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                if (found != null && found.first > mine) {
                    version.value = found.first; url = found.second; size = found.third; show.value = true; message.value = ""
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
        if (busy.value) return
        busy.value = true
        done.value = 0
        total.value = size
        message.value = "Stahuji…"
        val app = c.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val file = runCatching {
                val f = File(app.cacheDir, "share").apply { mkdirs() }.resolve("Skigroup.apk")
                val con = URL(url).openConnection()
                con.connectTimeout = 15_000
                con.readTimeout = 30_000
                val length = con.contentLengthLong.takeIf { it > 0 } ?: size
                con.getInputStream().use { input -> f.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var shown = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        read += n
                        // Stačí překreslit několikrát za vteřinu.
                        if (System.currentTimeMillis() - shown > 150) {
                            shown = System.currentTimeMillis()
                            val now = read
                            main.post { done.value = now; total.value = length }
                        }
                    }
                    // Neúplný soubor se neinstaluje.
                    check(length <= 0 || read == length)
                    main.post { done.value = read; total.value = length }
                } }
                f
            }.getOrNull()
            main.post {
                busy.value = false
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

private fun megabytes(b: Long) = String.format(java.util.Locale("cs"), "%.1f", b / 1048576.0)

@Composable
fun UpdateDialog() {
    if (!Update.show.value) return
    val c = LocalContext.current
    AlertDialog(
        onDismissRequest = { Update.show.value = false },
        title = { Text("Je dostupná nová verze") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Update.message.value.ifEmpty { "Skigroup 0.1.${Update.version.value}. Uložené dny i skupiny zůstanou." })
                if (Update.busy.value) {
                    val total = Update.total.value
                    Text(if (total > 0) "${megabytes(Update.done.value)} z ${megabytes(total)} MB" else "${megabytes(Update.done.value)} MB",
                        Modifier.align(Alignment.End), style = MaterialTheme.typography.labelMedium)
                    if (total > 0) LinearProgressIndicator(progress = { (Update.done.value.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text("Když Samsung instalaci zablokuje, vypni na chvíli Automatickou blokaci a potom ji zase zapni.",
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { c.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) { Text("Otevřít zabezpečení") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Update.install(c) }, enabled = !Update.busy.value) { Text("Aktualizovat") } },
        dismissButton = { TextButton(onClick = { Update.show.value = false }) { Text("Později") } },
    )
}
