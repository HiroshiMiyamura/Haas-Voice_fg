package com.studioyebisu.haasandroid

object HaasNative {
    init {
        System.loadLibrary("haas_android")
    }

    external fun nativeLoadModel(path: String, threads: Int): String
    external fun nativeTranscribePcm16(pcm16: ShortArray): String
    external fun nativeGetRssMb(): Double
}
