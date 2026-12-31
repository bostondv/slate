package com.slate.tv.data.dvr

import com.slate.tv.BuildConfig

/** Recording and downloads: in every build unless made with -Pslate.saving=off. */
val SAVING_SUPPORTED: Boolean = BuildConfig.SAVING
/** The build can record. Whether this device does is [DvrRepository.canRecord]: only TVs. */
val RECORDING_SUPPORTED: Boolean = SAVING_SUPPORTED
