package com.slate.tv.data.remote

import com.slate.tv.BuildConfig
import com.slate.tv.core.asKtor
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.io.asInputStream
import okhttp3.OkHttpClient

/** The client for this build's subtitle proxy. */
fun SubtitleClient(
    okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    proxyHostProvider: () -> String = { BuildConfig.CLOUD_HOST },
) = SubtitleClient(okHttpClient.asKtor(), proxyHostProvider)

suspend fun SubtitleClient.downloadToCache(
    fileId: Int,
    fileName: String,
    cacheDir: File,
    downloadPath: String,
): File {
    val subtitlesDir = File(cacheDir, "subtitles").apply { mkdirs() }
    subtitlesDir.listFiles()?.firstOrNull { it.name.startsWith("${fileId}_") && it.length() > 0L }?.let { return it }
    val safeName = SubtitleClient.sanitizeFileName(fileId, fileName)
    val targetFile = File(subtitlesDir, safeName)
    download(downloadPath) { source ->
        val partial = File(subtitlesDir, "partial_$safeName")
        source.asInputStream().use { input ->
            partial.outputStream().use { output -> input.copyTo(output) }
        }
        if (!partial.renameTo(targetFile)) throw IOException("The subtitle file could not be saved.")
    }
    return targetFile
}
