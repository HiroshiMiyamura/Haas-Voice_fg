package com.studioyebisu.haasandroid

import android.text.InputFilter
import android.content.Intent
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal class VoiceOptions(private val owner: MainActivity, private val changed: () -> Unit) {
    private val prefs = owner.voicePrefs

    fun show() {
        MaterialAlertDialogBuilder(owner)
            .setTitle("音声入力の設定")
            .setMultiChoiceItems(
                arrayOf("録音時に振動する", "文末の「。」を省く"),
                booleanArrayOf(prefs.getBoolean(VoiceText.HAPTICS, true), prefs.getBoolean(VoiceText.DROP_PERIOD, false)),
            ) { _, index, enabled ->
                val key = if (index == 0) VoiceText.HAPTICS else VoiceText.DROP_PERIOD
                prefs.edit().putBoolean(key, enabled).apply()
            }
            .setNeutralButton("使い方") { _, _ -> help() }
            .setNegativeButton(if (AppUpdates.settings(owner).notices && AppUpdates.available(owner) != null) "更新あり" else "アプリ更新") { _, _ ->
                owner.startActivity(Intent(owner, UpdateActivity::class.java))
            }
            .setPositiveButton("閉じる", null)
            .show()
    }

    private fun help() {
        MaterialAlertDialogBuilder(owner)
            .setTitle("フロートマイクの使い方")
            .setMessage(
                "入力欄をタップしてキーボードを開くと、ミント色の波形が現れます。波形をタップし、赤い点が明るくなったら話し、チェックで確定します。\n\n" +
                    "「入力中だけ表示」では、キーボードを閉じると録音が取り消されます。波形が出ない場合は「常に表示」に切り替えられます。\n\n" +
                    "短い一言なら、長押しで赤い点が出てから話し、離して確定。上に滑らせて離すと取り消せます。\n\n" +
                    "波形をそのままドラッグすると、録音せずに移動できます。直接入力後は、矢印が出ている間に元に戻せます。\n\n" +
                    "直接入力を使わない場合は「コピーする」を押して貼り付けます。\n\n録音は最長2分です。音声の認識は端末内で行い、録音は保存しません。",
            )
            .setPositiveButton("閉じる", null)
            .show()
    }

    fun dictionary() {
        val words = VoiceText.words(owner)
        if (words.isEmpty()) return edit(null)
        val entries = words.toSortedMap().entries.toList()
        MaterialAlertDialogBuilder(owner)
            .setTitle("単語登録")
            .setItems(entries.map { it.key + "   →   " + it.value }.toTypedArray()) { _, i -> edit(entries[i].key) }
            .setPositiveButton("追加") { _, _ -> edit(null) }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun edit(previous: String?) {
        val words = VoiceText.words(owner).toMutableMap()
        val section = LinearLayout(owner).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(label: String, value: String?): EditText {
            val field = EditText(owner).apply {
                hint = label
                setText(value)
                setSingleLine(true)
                filters = arrayOf(InputFilter.LengthFilter(80))
                importantForAutofill = EditText.IMPORTANT_FOR_AUTOFILL_NO
                isSaveEnabled = false
            }
            section.addView(field, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return field
        }
        val source = field("認識された文字（例 えびす）", previous)
        val replacement = field("入力したい表記（例 ヱビス）", previous?.let(words::get))
        val builder = MaterialAlertDialogBuilder(owner)
            .setTitle(if (previous == null) "単語を追加" else "単語を編集")
            .setMessage("認識した文字を、登録した表記に置き換えます。")
            .setView(section)
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("保存", null)
        if (previous != null) builder.setNeutralButton("削除") { _, _ ->
            MaterialAlertDialogBuilder(owner)
                .setTitle("この単語を削除しますか？")
                .setMessage(previous + "   →   " + words[previous])
                .setNegativeButton("キャンセル", null)
                .setPositiveButton("削除") { _, _ ->
                    words.remove(previous)
                    VoiceText.saveWords(owner, words)
                    changed()
                }.show()
        }
        val dialog = builder.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val from = source.text.toString().trim()
            val to = replacement.text.toString().trim()
            when {
                from.isEmpty() -> source.error = "置き換える文字を入力してください"
                to.isEmpty() -> replacement.error = "表記を入力してください"
                from != previous && words.containsKey(from) -> source.error = "すでに登録されています"
                from == to -> replacement.error = "違う表記を入力してください"
                else -> {
                    if (previous != null) words.remove(previous)
                    words[from] = to
                    VoiceText.saveWords(owner, words)
                    changed()
                    dialog.dismiss()
                }
            }
        }
    }
}
