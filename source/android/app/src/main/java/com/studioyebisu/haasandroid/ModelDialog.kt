package com.studioyebisu.haasandroid

import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal class ModelDialog(private val owner: MainActivity, private val pickFile: () -> Unit) {
    private val setup get() = ModelSetup.shared

    fun show() {
        val installed = HaasEngine.installedVariants(owner)
        val choices = ModelVariant.entries.filter { it.offered || it in installed }
        val labels = choices.map { "${it.title}　${state(it, installed)}\n${it.facts}" }
        MaterialAlertDialogBuilder(owner)
            .setTitle("認識モデル")
            .setItems(labels.toTypedArray()) { _, index -> details(choices[index]) }
            .setNeutralButton("ファイルから") { _, _ -> pickFile() }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun state(variant: ModelVariant, installed: Set<ModelVariant>) = when {
        variant == HaasEngine.loadedVariant -> "使用中"
        variant in installed -> "取得済み"
        else -> "未取得"
    }

    private fun details(variant: ModelVariant) {
        val installed = variant in HaasEngine.installedVariants(owner)
        val active = variant == HaasEngine.loadedVariant
        val busy = setup.status.busy
        val message = buildString {
            append(variant.pitch).append("\n容量 ").append(variant.size)
            variant.cer?.let {
                append(" · 文字誤り率 ").append(it)
                append("\n\n文字誤り率は Google FLEURS 日本語 test 650件の verbatim 評価で、低いほど正確です。雑音や専門用語の多い音声では変わります。")
            }
            append("\n\n")
            append(
                when {
                    busy -> "別のモデルを準備中です。完了してから選んでください。"
                    active -> "このモデルを使用中です。"
                    installed -> "端末に保存済みです。切り替え時にサイズと SHA-256 を照合し、開けない場合は今のモデルを使い続けます。"
                    else -> "Hugging Face から取得し、サイズと SHA-256 を照合してから切り替えます。失敗した場合は今のモデルを使い続けます。"
                },
            )
            append("取得済みのモデルは削除せずに残ります。")
        }
        val dialog = MaterialAlertDialogBuilder(owner)
            .setTitle(variant.title)
            .setMessage(message)
            .setNegativeButton("戻る") { _, _ -> show() }
        if (!busy && !active) {
            if (installed) {
                dialog.setPositiveButton("切り替える") { _, _ -> request(setup.switch(owner, variant)) }
                if (variant.offered) dialog.setNeutralButton("再取得") { _, _ -> request(setup.download(owner, variant)) }
            } else {
                dialog.setPositiveButton("ダウンロード") { _, _ -> request(setup.download(owner, variant)) }
            }
        }
        dialog.show()
    }

    private fun request(started: Boolean) {
        if (!started) Toast.makeText(owner, "別のモデルを準備中です", Toast.LENGTH_SHORT).show()
    }
}
