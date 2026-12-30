package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class Update(val version: String, val apkUrl: String)

private fun open(url: String): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 60_000
        setRequestProperty("User-Agent", "GS3101Manager")
    }

private fun versionNumber(text: String): Int {
    val parts = text.removePrefix("v").split(".").map { it.toInt() }
    return parts[0] * 10000 + parts[1] * 100 + parts[2]
}

/** Latest GitHub release, only if it is newer than this app. Any failure means "no update". */
private suspend fun findUpdate(): Update? = withContext(Dispatchers.IO) {
    if (BuildConfig.GITHUB_REPO.isEmpty()) return@withContext null
    runCatching {
        val body = open("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            .inputStream.bufferedReader().use { it.readText() }
        val release = JSONObject(body)
        val version = release.getString("tag_name").removePrefix("v")
        if (versionNumber(version) <= BuildConfig.VERSION_CODE) return@runCatching null
        val assets = release.getJSONArray("assets")
        (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") }
            ?.let { Update(version, it.getString("browser_download_url")) }
    }.getOrNull()
}

private suspend fun download(context: Context, update: Update): File? = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "update-${update.version}.apk")
        val partial = File(dir, "update.part")
        open(update.apkUrl).inputStream.use { input ->
            partial.outputStream().use { input.copyTo(it) }
        }
        apk.delete()
        if (partial.renameTo(apk)) apk else null
    }.getOrNull()
}

/** Returns false if the user must first allow installs from this app. */
private fun install(context: Context, apk: File): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        )
        return false
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    return true
}

@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { update = findUpdate() }

    val current = update ?: return
    AlertDialog(
        onDismissRequest = { if (!busy) update = null },
        title = { Text("Update available") },
        text = {
            Text(message.ifEmpty { "Version ${current.version} is ready. You have ${BuildConfig.VERSION_NAME}." })
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        message = "Downloading..."
                        val file = apk ?: download(context, current)
                        apk = file
                        message = when {
                            file == null -> "Download failed. Check internet and try again."
                            install(context, file) -> "Confirm the installation on screen."
                            else -> "Allow installs from this app, come back, then tap Update again."
                        }
                        busy = false
                    }
                }
            ) { Text("Update") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { update = null }) { Text("Later") }
        }
    )
}
