package com.slate.tv.data.remote

import kotlinx.io.IOException

/** A provider answered with an error status. Deliberately carries no URL. */
class ProviderHttpException(val code: Int) : IOException("Provider request failed ($code)")
