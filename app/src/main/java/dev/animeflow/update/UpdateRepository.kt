package dev.animeflow.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class UpdateRelease(
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val sha256: String,
    val notes: String
)

object UpdateRepository {
    const val UPDATES_REPOSITORY = "Chronaux/AnimeFlow-Updates"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.MINUTES)
        .build()

    private val manifestClient = client.newBuilder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    fun installedVersion(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** Runs on app launch; retains an installer until package version has changed. */
    fun cleanupAfterInstall(context: Context) {
        val store = context.getSharedPreferences("update_state", Context.MODE_PRIVATE)
        val current = installedVersion(context)
        val previous = store.getLong("installed_version", -1L)
        if (previous != current) {
            File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
            store.edit().putLong("installed_version", current).apply()
        }
    }

    /** Returns null when no newer *published* release exists. */
    suspend fun check(context: Context): UpdateRelease? = withContext(Dispatchers.IO) {
        val current = installedVersion(context)
        suspendCancellableCoroutine { continuation ->
            val call = manifestClient.newCall(freshManifestRequest())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("Сервер обновлений: HTTP ${it.code}")
                            val source = it.body?.source() ?: throw IOException("Пустой ответ сервера обновлений")
                            if (source.request(64_001L)) throw IOException("Слишком большой манифест")
                            parseLatestRelease(source.readUtf8(), current)
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    suspend fun download(
        context: Context,
        release: UpdateRelease,
        progress: suspend (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (release.versionCode <= installedVersion(context)) throw IOException("Версия уже установлена")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "AnimeFlow-${release.versionName}.apk")
        val partial = File(dir, "AnimeFlow-${release.versionName}.part")
        partial.delete()
        apk.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val request = Request.Builder().url(release.url)
                .header("Accept", "application/vnd.android.package-archive")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Загрузка APK: HTTP ${response.code}")
                val body = response.body ?: throw IOException("Пустой APK")
                val declared = body.contentLength()
                if (declared > MAX_APK_BYTES) throw IOException("Размер APK превышает лимит")
                var bytes = 0L
                var reported = -1
                partial.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            bytes += read
                            if (bytes > MAX_APK_BYTES) throw IOException("Размер APK превышает лимит")
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            if (declared > 0) {
                                val percentage = (bytes * 100 / declared).toInt().coerceIn(0, 100)
                                if (percentage >= reported + 2) {
                                    reported = percentage
                                    withContext(Dispatchers.Main) { progress(percentage) }
                                }
                            }
                        }
                    }
                }
                if (bytes == 0L || (declared >= 0 && bytes != declared)) {
                    throw IOException("Неполная загрузка APK")
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
            if (!hash.equals(release.sha256, ignoreCase = true)) {
                throw IOException("SHA-256 APK не совпадает с опубликованной контрольной суммой")
            }
            // Android package parser can require the .apk extension.
            if (!partial.renameTo(apk)) throw IOException("Не удалось сохранить APK")
            val flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            val packageInfo = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            val installed = context.packageManager.getPackageInfo(context.packageName, flags)
            val trusted = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
            if (trusted.isEmpty() || trusted != packageInfo?.signingInfo?.apkContentsSigners?.toSet())
                throw IOException("Подпись APK не совпадает с установленным приложением")
            if (packageInfo == null || packageInfo.packageName != context.packageName ||
                packageInfo.longVersionCode != release.versionCode || packageInfo.versionName != release.versionName ||
                packageInfo.longVersionCode <= installed.longVersionCode) {
                throw IOException("APK содержит другой пакет или номер версии")
            }
            withContext(Dispatchers.Main) { progress(100) }
            apk
        } catch (e: Exception) {
            partial.delete()
            apk.delete()
            throw e
        }
    }

    /**
     * Only the Android package installer can install the package.
     * Caller should offer a repeat 'Install' action after granting permission.
     */
    fun startSystemInstaller(context: Context, apk: File): Boolean {
        if (!apk.isFile) throw IOException("Файл обновления отсутствует")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.updates.fileprovider", apk
        )
        val installer = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(installer)
        return true
    }
}

/** Unique URL bypasses stale CDN entries; no-cache also requests revalidation from proxies. */
internal fun freshManifestRequest(nonce: String = UUID.randomUUID().toString()): Request {
    val url = "https://raw.githubusercontent.com/Chronaux/AnimeFlow-Updates/main/latest.json"
        .toHttpUrl().newBuilder().addQueryParameter("check", nonce).build()
    return Request.Builder().url(url)
        .header("Accept", "application/json")
        .cacheControl(CacheControl.Builder().noCache().noStore().build())
        .build()
}

/** Pure parser for local unit tests. Never install arbitrary URLs from manifest data. */
internal fun parseLatestRelease(json: String, currentVersionCode: Long): UpdateRelease? {
    val obj = JSONObject(json)
    if (obj.optInt("schema") != 1) throw IOException("Неподдерживаемый формат обновлений")
    if (obj.optString("packageName") != "dev.animeflow") {
        throw IOException("Неверный идентификатор приложения")
    }
    val code = obj.optLong("versionCode", -1)
    if (code <= currentVersionCode) return null
    val name = obj.optString("versionName")
    if (!name.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.]+)?"))) {
        throw IOException("Недопустимая версия обновления")
    }
    val url = obj.optString("apkUrl")
    val expected = "https://github.com/Chronaux/AnimeFlow-Updates/releases/download/v$name/AnimeFlow-$name.apk"
    if (url != expected) throw IOException("Недопустимый адрес APK")
    val hash = obj.optString("sha256")
    if (!hash.matches(Regex("[a-fA-F0-9]{64}"))) throw IOException("Нет контрольной суммы SHA-256")
    return UpdateRelease(code, name, url, hash.lowercase(Locale.ROOT),
        obj.optString("notes").take(1_500))
}
