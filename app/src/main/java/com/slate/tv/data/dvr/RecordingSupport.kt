package com.slate.tv.data.dvr

import com.slate.tv.BuildConfig

/** Play builds ship no recording: recording streams is a removal risk under the store's rules. */
val RECORDING_SUPPORTED: Boolean = BuildConfig.STORE == "direct"
