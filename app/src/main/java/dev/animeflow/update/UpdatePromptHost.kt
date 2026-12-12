package dev.animeflow.update

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.File

/**
 * Foreground checks, optional manual check, and system-installer handoff.
 * Installation is never automatic or silent; the Android confirmation screen is required.
 */
@Composable
fun UpdatePromptHost(checkRequest: Int, automaticPromptAllowed: Boolean = true) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val checkMutex = remember { Mutex() }
    var deferredVersion by rememberSaveable { mutableLongStateOf(-1L) }
    var manualPrompt by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<UpdateRelease?>(null) }
    var downloadProgress by remember { mutableIntStateOf(-1) }
    var downloading by remember { mutableStateOf(false) }
    var apk by remember { mutableStateOf<File?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var waitingForPermission by remember { mutableStateOf(false) }

    suspend fun checkForUpdate(manual: Boolean): Unit = checkMutex.withLock {
        // Never replace a visible/pending offer or reset a downloaded APK.
        if (release != null || downloading || apk != null) {
            if (manual && release != null) manualPrompt = true
            return@withLock
        }
        try {
            val available = UpdateRepository.check(context)
            if (available != null && shouldOfferUpdate(available.versionCode, deferredVersion, manual)) {
                release = available
                manualPrompt = manual
                info = null
                downloadProgress = -1
                waitingForPermission = false
            } else if (available == null && manual) {
                info = "Установлена актуальная версия AnimeFlow."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (manual) info = e.message ?: "Не удалось проверить обновления"
            // Automatic failures are retried on the next foreground check.
        }
        Unit
    }

    LaunchedEffect(lifecycle) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { UpdateRepository.cleanupAfterInstall(context) }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            runForegroundUpdateChecks { checkForUpdate(manual = false) }
        }
    }
    LaunchedEffect(checkRequest) {
        if (checkRequest > 0) checkForUpdate(manual = true)
    }

    fun deferUpdate() {
        deferredVersion = maxOf(deferredVersion, release?.versionCode ?: -1L)
        release = null
        apk = null
        manualPrompt = false
    }

    val available = release
    if (available != null && (automaticPromptAllowed || manualPrompt || downloading || apk != null)) {
        AlertDialog(
            onDismissRequest = { if (!downloading) deferUpdate() },
            title = { Text("Доступно обновление · ${available.versionName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (available.notes.isNotBlank()) Text(available.notes)
                    Text("Текущая версия: ${UpdateRepository.installedVersion(context)} (код сборки)")
                    when {
                        downloading -> {
                            Text("Скачивание APK: ${if (downloadProgress >= 0) "$downloadProgress%" else "подключение…"}")
                            if (downloadProgress >= 0) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        apk != null && waitingForPermission ->
                            Text("Разреши установку из AnimeFlow в открывшихся настройках, " +
                                "затем вернись и снова нажми «Установить».")
                        apk != null ->
                            Text("Загрузка проверена по SHA-256. Android запросит подтверждение установки.")
                        else ->
                            Text("APK загрузится из публичного GitHub Releases. " +
                                "Обновление не затронет избранное, если подпись установленных " +
                                "версий совпадает.")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !downloading,
                    onClick = {
                        if (apk == null) {
                            downloading = true
                            downloadProgress = -1
                            scope.launch {
                                try {
                                    val file = UpdateRepository.download(context, available) {
                                        downloadProgress = it
                                    }
                                    apk = file
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    info = e.message ?: "Ошибка скачивания обновления"
                                } finally {
                                    downloading = false
                                }
                            }
                        } else {
                            try {
                                waitingForPermission = !UpdateRepository.startSystemInstaller(
                                    context, apk!!
                                )
                            } catch (e: Exception) {
                                info = e.message ?: "Не удалось запустить установщик Android"
                            }
                        }
                    }
                ) { Text(if (apk != null) "Установить" else "Скачать") }
            },
            dismissButton = {
                TextButton(
                    enabled = !downloading,
                    onClick = { deferUpdate() }
                ) { Text("Позже") }
            }
        )
    }

    val message = info
    if (message != null) {
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("Обновления AnimeFlow") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { info = null }) { Text("Понятно") }
            }
        )
    }
}
