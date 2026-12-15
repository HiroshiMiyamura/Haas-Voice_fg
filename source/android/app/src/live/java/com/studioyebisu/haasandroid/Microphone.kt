package com.studioyebisu.haasandroid

import android.content.Context

internal fun microphone(@Suppress("UNUSED_PARAMETER") context: Context): () -> DictationAudioInput =
    AudioCapture::open
