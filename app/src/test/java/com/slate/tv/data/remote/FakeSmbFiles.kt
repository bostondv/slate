package com.slate.tv.data.remote

import com.slate.tv.domain.DvrSmbConfig
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** A share held in memory: file paths and their bytes; folders are implied. */
class FakeSmbFiles(vararg paths: String) : SmbFiles {
    val contents = linkedMapOf<String, ByteArray>().apply { paths.forEach { put(it, it.toByteArray()) } }

    override fun <T> browse(config: DvrSmbConfig, block: (SmbDirectory) -> T): T = block(
        SmbDirectory { folder ->
            val prefix = if (folder.isEmpty()) "" else "$folder/"
            val below = contents.keys.filter { it.startsWith(prefix) }
            if (folder.isNotEmpty() && below.isEmpty()) throw IOException("No folder $folder")
            below.map { it.removePrefix(prefix) }.groupBy { it.substringBefore('/') }.map { (name, rest) ->
                val path = prefix + name
                SmbEntry(path, rest.any { '/' in it }, contents[path]?.size?.toLong() ?: 0L, 1_700_000_000_000)
            }
        },
    )

    override fun length(config: DvrSmbConfig, path: String): Long = file(path).size.toLong()

    override fun open(config: DvrSmbConfig, path: String, offset: Long): InputStream =
        file(path).let { ByteArrayInputStream(it, offset.toInt(), it.size - offset.toInt()) }

    private fun file(path: String) = contents[path] ?: throw IOException("No file $path")
}
