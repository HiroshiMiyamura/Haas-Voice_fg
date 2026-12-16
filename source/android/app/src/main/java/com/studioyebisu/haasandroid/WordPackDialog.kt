package com.studioyebisu.haasandroid

import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

internal class WordPackDialog(private val owner: MainActivity) {
    private val prefs get() = owner.voicePrefs

    fun show() {
        val labels = WordPack.entries.map { pack ->
            val status = when {
                pack.bundled -> if (prefs.getBoolean(pack.key, true)) "オン" else "オフ"
                prefs.contains(pack.key) -> "追加済み"
                else -> "未取得"
            }
            val group = if (pack.bundled) "標準" else "追加"
            "$group · ${pack.title}　$status"
        }
        MaterialAlertDialogBuilder(owner)
            .setTitle("専門辞書")
            .setItems(labels.toTypedArray()) { _, index -> details(WordPack.entries[index]) }
            .setNegativeButton("閉じる", null)
            .setNeutralButton("使い方") { _, _ ->
                MaterialAlertDialogBuilder(owner)
                    .setTitle("専門辞書の使い方")
                    .setMessage("標準辞書は通信なしで使えます。認識した文字が長く一致するものから置換し、同じ文字なら個人の単語登録を優先します。\n\n追加辞書は選んだときだけ GitHub から取得します。音声や個人辞書は送信しません。\n\n追加辞書の出典　jiiiko000/google-ime-dict（Apache-2.0）。読みが4文字以上で英字を含む表記を抽出し、読みをカタカナに変換します。")
                    .setPositiveButton("戻る") { _, _ -> show() }.show()
            }.show()
    }

    private fun details(pack: WordPack) {
        val installed = pack.bundled || prefs.contains(pack.key)
        val enabled = pack.bundled && prefs.getBoolean(pack.key, true)
        val builder = MaterialAlertDialogBuilder(owner).setTitle(pack.title)
            .setNegativeButton("戻る") { _, _ -> show() }
        if (installed) {
            val entries = TechDictionary.entries(owner, pack)
            builder.setTitle("${pack.title}（${entries.size}件）")
                .setItems(entries.map { "${it.key} → ${it.value}" }.toTypedArray(), null)
            if (pack.bundled) {
                builder.setPositiveButton(if (enabled) "オフにする" else "オンにする") { _, _ ->
                    prefs.edit().putBoolean(pack.key, !enabled).apply()
                    show()
                }
            } else {
                builder.setPositiveButton("削除") { _, _ ->
                    prefs.edit().remove(pack.key).apply()
                    show()
                }
            }
        } else {
            builder.setMessage("GitHub から辞書を取得して端末に保存します。個人の単語登録はそのまま残ります。\n\n提供元　jiiiko000/google-ime-dict\nApache License 2.0")
                .setPositiveButton("ダウンロード") { _, _ -> download(pack) }
        }
        builder.show()
    }

    private fun download(pack: WordPack) {
        val dialog = MaterialAlertDialogBuilder(owner)
            .setTitle(pack.title).setMessage("辞書を確認しています…")
            .setNegativeButton("キャンセル", null).show()
        thread(name = "HaasDictionary") {
            val data = runCatching { pack.fetch() }.getOrNull()
            owner.runOnUiThread {
                if (owner.isFinishing || owner.isDestroyed || !dialog.isShowing) return@runOnUiThread
                dialog.dismiss()
                if (data != null) {
                    prefs.edit().putString(pack.key, data).apply()
                    Toast.makeText(owner, "辞書を追加しました", Toast.LENGTH_SHORT).show()
                    details(pack)
                } else {
                    MaterialAlertDialogBuilder(owner)
                        .setTitle("辞書を追加できませんでした")
                        .setMessage("通信またはファイルの確認に失敗しました。保存済みの辞書は変更していません。")
                        .setPositiveButton("再試行") { _, _ -> download(pack) }
                        .setNegativeButton("閉じる", null).show()
                }
            }
        }
    }
}
