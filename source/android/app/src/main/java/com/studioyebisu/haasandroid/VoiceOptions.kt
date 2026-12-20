package com.studioyebisu.haasandroid

import android.text.InputFilter
import android.content.Context
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
                    "波形をつかんですぐに円を描き、指を離すと単語を登録できます。右回りでも左回りでも使えます。\n\n" +
                    "「入力中だけ表示」では、キーボードを閉じると録音が取り消されます。波形が出ない場合は「常に表示」に切り替えられます。\n\n" +
                    "短い一言なら、長押しで赤い点が出てから話し、離して確定。上に滑らせて離すと取り消せます。\n\n" +
                    "波形をそのままドラッグすると、録音せずに移動できます。直接入力後は、矢印が出ている間に元に戻せます。\n\n" +
                    "直接入力を使わない場合は「コピーする」を押して貼り付けます。\n\n" +
                        "決済アプリなどでユーザー補助の無効化を求められた場合は、ホームの「直接入力」下の案内からHaasのユーザー補助を無効化してください。ホームの「音声キーボード」ならユーザー補助なしで直接入力でき、左端のキー1タップで元のキーボードに戻れます。\n\n" +
                        "録音は最長2分です。音声の認識は端末内で行い、録音は保存しません。",
            )
            .setPositiveButton("閉じる", null)
            .show()
    }

    fun dictionary() {
        val words = VoiceText.words(owner)
        val entries = words.toSortedMap().entries.toList()
        val builder = MaterialAlertDialogBuilder(owner)
            .setTitle("個人の単語登録")
            .setNeutralButton("専門辞書") { _, _ -> WordPackDialog(owner).show() }
            .setPositiveButton("追加") { _, _ -> edit(null) }
            .setNegativeButton("閉じる", null)
        if (entries.isEmpty()) builder.setMessage("「追加」で自分の単語を登録できます。開発用語やAIモデル名の設定は「専門辞書」から開けます。")
        else builder.setItems(entries.map { it.key + "   →   " + it.value }.toTypedArray()) { _, i -> edit(entries[i].key) }
        builder.show()
    }

    private fun edit(previous: String?) {
        WordEditor(owner, changed).create(previous).show()
    }
}

internal class WordEditor(private val owner: Context, private val changed: () -> Unit) {
    fun create(previous: String? = null, quick: Boolean = false): AlertDialog {
        val words = VoiceText.words(owner)
        val section = LinearLayout(owner).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(label: String, value: String?, action: Int): EditText {
            val field = EditText(owner).apply {
                hint = label
                setText(value)
                setSingleLine(true)
                imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                filters = arrayOf(InputFilter.LengthFilter(80))
                importantForAutofill = EditText.IMPORTANT_FOR_AUTOFILL_NO
                isSaveEnabled = false
            }
            section.addView(field, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return field
        }
        val source = field("認識された文字（例 えびす）", previous, EditorInfo.IME_ACTION_NEXT)
        val replacement = field("入力したい表記（例 ヱビス）", previous?.let(words::get), EditorInfo.IME_ACTION_DONE)
        val builder = MaterialAlertDialogBuilder(owner)
            .setTitle(if (previous == null) "単語を追加" else "単語を編集")
            .setView(section)
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("保存", null)
        if (!quick) builder.setMessage("認識した文字を、登録した表記に置き換えます。")
        if (previous != null) builder.setNeutralButton("削除") { _, _ ->
            MaterialAlertDialogBuilder(owner)
                .setTitle("この単語を削除しますか？")
                .setMessage(previous + "   →   " + words[previous])
                .setNegativeButton("キャンセル", null)
                .setPositiveButton("削除") { _, _ ->
                    VoiceText.saveWords(owner, VoiceText.words(owner) - previous)
                    changed()
                }.show()
        }
        val dialog = builder.create()
        fun save() {
            if (quick && !owner.isDictationUnlocked()) return dialog.dismiss()
            val current = VoiceText.words(owner).toMutableMap()
            val from = source.text.toString().trim()
            val to = replacement.text.toString().trim()
            val (field, message) = when {
                from.isEmpty() -> source to "置き換える文字を入力してください"
                to.isEmpty() -> replacement to "表記を入力してください"
                from != previous && current.containsKey(from) -> source to "すでに登録されています"
                from == to -> replacement to "違う表記を入力してください"
                else -> {
                    if (previous != null) current.remove(previous)
                    current[from] = to
                    VoiceText.saveWords(owner, current)
                    changed()
                    dialog.dismiss()
                    return
                }
            }
            field.requestFocus()
            field.error = message
        }
        source.setOnEditorActionListener { _, action, _ ->
            action == EditorInfo.IME_ACTION_NEXT && replacement.requestFocus()
        }
        replacement.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                save()
                true
            }
        }
        if (quick) dialog.window?.apply {
            setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
            if (quick) {
                val metrics = owner.resources.displayMetrics
                dialog.window?.setLayout(minOf(metrics.widthPixels, (380 * metrics.density).toInt()),
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                source.requestFocus()
                source.post {
                    if (source.isAttachedToWindow) owner.getSystemService(InputMethodManager::class.java)
                        .showSoftInput(source, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        return dialog
    }
}
