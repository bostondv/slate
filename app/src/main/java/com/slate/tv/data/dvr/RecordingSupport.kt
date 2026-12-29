package com.slate.tv.data.dvr

import com.slate.tv.BuildConfig

/**
 * Recording and downloads. Play builds ship neither unless built with -Pslate.saving=on: saving streams is a
 * removal risk under the store's rules.
 */
val SAVING_SUPPORTED: Boolean = BuildConfig.SAVING
val RECORDING_SUPPORTED: Boolean = SAVING_SUPPORTED
