package com.slate.tv.data.source

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import java.io.InputStream
import okio.buffer
import okio.source

/** Loads artwork only a source's adapter can read, such as a poster file on a shared folder. */
class SourceImageFetcher(
    private val url: String,
    private val options: Options,
    private val open: suspend (String) -> InputStream?,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val stream = open(url) ?: return null
        return SourceResult(
            source = ImageSource(stream.source().buffer(), options.context),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val open: suspend (String) -> InputStream?) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            data.toString().takeIf { MediaSourceUri.parse(it) != null }
                ?.let { SourceImageFetcher(it, options, open) }
    }
}
