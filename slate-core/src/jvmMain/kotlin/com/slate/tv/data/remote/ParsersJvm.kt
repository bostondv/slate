package com.slate.tv.data.remote

import com.slate.tv.core.asKtor
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import java.io.InputStream
import kotlinx.datetime.Clock
import kotlinx.io.asSource
import kotlinx.io.buffered
import okhttp3.OkHttpClient

fun XmltvParser(okHttpClient: OkHttpClient) = XmltvParser(okHttpClient.asKtor())

suspend fun XmltvParser.parseStream(
    inputStream: InputStream,
    activeChannelIds: Set<String>,
    nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
    batchSize: Int = XmltvParser.DEFAULT_BATCH_SIZE,
    movieMatcher: ((String) -> Pair<Int, String>?)? = null,
    catchUpChannelIds: Set<String> = emptySet(),
    onBatch: suspend (List<EpgProgrammeEntity>) -> Unit,
): Int = parseStream(
    inputStream.asSource().buffered(),
    activeChannelIds,
    nowEpochMs,
    batchSize,
    movieMatcher,
    catchUpChannelIds,
    onBatch,
)

fun TitleRatings.Companion.parse(stream: InputStream): TitleRatings = parse(stream.asSource().buffered())

suspend fun TmdbSnapshotClient.parseSnapshotStream(
    rawStream: InputStream,
    batchSize: Int = TmdbSnapshotClient.DEFAULT_BATCH_SIZE,
    onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
): Int = parseSnapshotStream(rawStream.asSource().buffered(), batchSize, onBatch)
