package com.studioyebisu.haasandroid

import java.net.URI
import java.util.Locale

private const val V15_OUTPUT =
    "https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/resolve/" +
        "fcf26b08e09086a101995644c6d29cfc28cf9563/output"

internal enum class ModelVariant(
    val id: String,
    val title: String,
    val pitch: String,
    val filename: String,
    val bytes: Long,
    val sha256: String,
    val cer: String?,
    url: String?,
) {
    V15_TERNARY(
        id = "v1.5-ternary",
        title = "三値版 v1.5",
        pitch = "容量を抑えたい",
        filename = "haas-ja-v1.5-ternary.safetensors",
        bytes = 176_211_094L,
        sha256 = "7336e3c5430803d504587f0365b16488f444116f6c6b8f087c57ceb62f0ab1c7",
        cer = "4.97%",
        url = "$V15_OUTPUT/haas-ja-ternary.safetensors",
    ),
    V15_Q4(
        id = "v1.5-q4",
        title = "4ビット版 v1.5",
        pitch = "原版に近い認識精度を重視",
        filename = "haas-ja-v1.5-q4.safetensors",
        bytes = 338_528_822L,
        sha256 = "559901173f1b651fea2d6c776d3eef2b1b69a857b7a31cb7043a38c05c62443f",
        cer = "4.06%",
        url = "$V15_OUTPUT/haas-ja-q4.safetensors",
    ),
    V10_TERNARY(
        id = "v1.0-ternary",
        title = "三値版 v1.0",
        pitch = "以前の版",
        filename = "haas-ja-ternary.safetensors",
        bytes = 174_627_045L,
        sha256 = "d213d05ce39b86a345ed165eec036d3620b040c0945ca66508297b98d3b5d84f",
        cer = null,
        url = null,
    );

    val downloadUri: URI? = url?.let(::URI)
    val offered: Boolean get() = downloadUri != null
    val size: String get() = String.format(Locale.ROOT, "%.2f MiB", bytes / 1_048_576.0)
    val facts: String get() = cer?.let { "$size · 文字誤り率 $it" } ?: "$size · 旧版"

    companion object {
        val downloads: List<ModelVariant> = entries.filter { it.offered }

        fun fromId(id: String?): ModelVariant? = entries.firstOrNull { it.id == id }

        fun ofSize(bytes: Long?): ModelVariant? = entries.firstOrNull { it.bytes == bytes }
    }
}
