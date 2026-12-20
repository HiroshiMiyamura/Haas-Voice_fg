package com.studioyebisu.haasandroid

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ProgressBar
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private enum class MicAction { MEMO, FLOAT }
    private enum class Memo { IDLE, RECORDING, PROCESSING }

    private lateinit var editor: EditText
    private lateinit var mic: TextView
    private lateinit var subtitle: TextView
    private lateinit var toggle: MaterialSwitch
    private lateinit var wave: VoiceWaveView
    private lateinit var session: DictationSession
    private var memo = Memo.IDLE
    private var memoTarget: EditorState? = null
    private val modelChanged: () -> Unit = { refresh() }
    private val updateListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppUpdates.CHECKED) showUpdate()
        if (key == VoiceText.WORDS || key?.startsWith("pack.") == true) showWordCount()
    }
    private var requested: MicAction? = null
    private var hasDirect = false
    private var syncingDirect = false
    private var lastSecond = -1
    @Volatile private var tapCount = 0
    private var disabledMic = false
    private val connectionChanged: () -> Unit = {
        if ((HaasAccessibilityService.instance != null) != hasDirect) refresh()
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = requested
        requested = null
        if (ok) {
            if (action == MicAction.FLOAT) startFloat() else if (action == MicAction.MEMO) beginMemo()
        } else {
            disabledMic = !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            message("音声入力にはマイクの許可が必要です")
            refresh()
        }
    }
    private val overlay = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(this)) startFloat()
        else {
            message("「他のアプリの上に表示」をオンにしてください")
            refresh()
        }
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        launchFloat()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        AppUpdates.initialize(applicationContext)
        // Debug: 7-tap hidden toggle to switch FLOATING_AUTO_PASTE_MODE
        findViewById<View>(R.id.settingsCard).setOnTouchListener { _, _ ->
            tapCount++
            if (tapCount >= 7) {
                tapCount = 0
                val current = voicePrefs.getString(VoiceText.FLOATING_AUTO_PASTE_MODE, "clipboard_only")
                val next = if (current == "clipboard_and_paste") "clipboard_only" else "clipboard_and_paste"
                voicePrefs.edit().putString(VoiceText.FLOATING_AUTO_PASTE_MODE, next).apply()
                Log.d("HaasDiag", "MainActivity.onCreate: mode switched to $next")
            }
            false
        }
        val openUpdates = View.OnClickListener {
            startActivity(Intent(this, UpdateActivity::class.java))
        }
        findViewById<View>(R.id.updateBanner).setOnClickListener(openUpdates)
        findViewById<View>(R.id.openUpdates).setOnClickListener(openUpdates)
        findViewById<View>(R.id.dictionaryDownloads).setOnClickListener { WordPackDialog(this).show() }
        findViewById<View>(R.id.settingsCard).clipToOutline = true
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.page)) { view, insets ->
            val area = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(area.left, area.top, area.right, area.bottom)
            insets
        }
        toggle = findViewById(R.id.floatingToggleBtn)
        editor = findViewById(R.id.testInputEdit)
        mic = findViewById(R.id.recordBtn)
        wave = findViewById(R.id.memoWave)
        subtitle = findViewById(R.id.memoStatus)
        session = DictationSession(
            applicationContext,
            onReady = {
                if (voicePrefs.getBoolean(VoiceText.HAPTICS, true)) {
                    mic.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            },
            onLevel = { power, elapsed ->
                wave.pushLevel(power)
                val sec = elapsed.toInt()
                if (lastSecond != sec) {
                    lastSecond = sec
                    mic.text = String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
                }
            },
            onProcessing = { renderMemo(Memo.PROCESSING) },
            onResult = ::finishMemo,
            onError = { renderMemo(Memo.IDLE, it) },
        )
        findViewById<View>(R.id.downloadBtn).setOnClickListener { importModel(null) }
        findViewById<View>(R.id.pickFileBtn).setOnClickListener { pickFile.launch(arrayOf("*/*")) }
        toggle.isSaveEnabled = false
        toggle.setOnCheckedChangeListener { _, enabled ->
            if (enabled == FloatingVoiceService.isRunning) return@setOnCheckedChangeListener
            if (!enabled) {
                stopService(Intent(this, FloatingVoiceService::class.java))
            } else {
                toggle.isChecked = false
                startFloat()
            }
        }
        findViewById<View>(R.id.visibilityBtn).setOnClickListener { chooseVisibility() }
        val direct = findViewById<MaterialSwitch>(R.id.directToggle)
        direct.setOnCheckedChangeListener { _, enabled ->
            if (syncingDirect) return@setOnCheckedChangeListener
            voicePrefs.edit().putBoolean(VoiceText.DIRECT_INPUT, enabled).apply()
            refresh()
            if (enabled && !hasDirect) openDirectSettings()
        }
        findViewById<View>(R.id.a11ySettingsBtn).apply {
            isVisible = Build.VERSION.SDK_INT >= 33
            setOnClickListener { direct.performClick() }
        }
        findViewById<View>(R.id.directHelp).apply {
            isVisible = Build.VERSION.SDK_INT >= 33
            setOnClickListener { showDirectSettings() }
        }
        findViewById<View>(R.id.imePickerBtn).setOnClickListener {
            if (imeEnabled()) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            else startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<View>(R.id.wordsBtn).setOnClickListener { VoiceOptions(this, ::refresh).dictionary() }
        findViewById<View>(R.id.options).setOnClickListener { VoiceOptions(this, ::refresh).show() }
        findViewById<View>(R.id.cancelBtn).setOnClickListener { cancelMemo() }
        findViewById<View>(R.id.copyBtn).setOnClickListener {
            if (VoiceText.copy(this, editor.text.toString())) message("コピーしました")
        }
        findViewById<View>(R.id.clearBtn).setOnClickListener {
            val previous = editor.text.toString()
            editor.text.clear()
            Snackbar.make(editor, "メモを消しました", Snackbar.LENGTH_LONG)
                .setAction("元に戻す") { editor.text.insert(0, previous) }.show()
        }
        editor.doAfterTextChanged { updateMemoActions() }
        bindMic()
        ModelSetup.shared.prepare(applicationContext)
        renderMemo(Memo.IDLE)
    }

    override fun onStart() {
        super.onStart()
        AppUpdates.preferences(this).registerOnSharedPreferenceChangeListener(updateListener)
        voicePrefs.registerOnSharedPreferenceChangeListener(updateListener)
        FloatingVoiceService.onRunningChanged = ::refresh
        HaasAccessibilityService.listeners.add(connectionChanged)
        ModelSetup.shared.attach(modelChanged)
    }

    override fun onResume() {
        super.onResume()
        showUpdate()
        refresh()
    }

    override fun onStop() {
        AppUpdates.preferences(this).unregisterOnSharedPreferenceChangeListener(updateListener)
        voicePrefs.unregisterOnSharedPreferenceChangeListener(updateListener)
        ModelSetup.shared.detach(modelChanged)
        HaasAccessibilityService.listeners.remove(connectionChanged)
        FloatingVoiceService.onRunningChanged = null
        if (memo != Memo.IDLE) cancelMemo()
        super.onStop()
    }

    override fun onDestroy() {
        session.cancel()
        super.onDestroy()
    }

    private fun requireMic(action: MicAction): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        if (disabledMic) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            requested = action
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
        return false
    }

    private fun startFloat() {
        if (!requireMic(MicAction.FLOAT)) return
        if (!Settings.canDrawOverlays(this)) {
            overlay.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !voicePrefs.getBoolean("askedNotifications", false)
        ) {
            voicePrefs.edit().putBoolean("askedNotifications", true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchFloat()
    }

    private fun launchFloat() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, FloatingVoiceService::class.java))
        } catch (_: IllegalStateException) {
            message("アプリを開いた状態でマイクをオンにしてください")
        } catch (_: SecurityException) {
            message("マイクと重ねて表示の権限を確認してください")
        }
    }

    private fun openDirectSettings() {
        val component = android.content.ComponentName(this, HaasAccessibilityService::class.java)
        try {
            startActivity(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, component.flattenToString()))
        } catch (_: android.content.ActivityNotFoundException) {
            openAccessibilityList()
        } catch (_: SecurityException) {
            openAccessibilityList()
        }
    }

    private fun openAccessibilityList() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            message("端末の設定から「ユーザー補助」を開いてください")
        }
    }

    private fun showDirectSettings() {
        if (Build.VERSION.SDK_INT < 33) return
        MaterialAlertDialogBuilder(this)
            .setTitle("いつものキーボードに直接入力")
            .setMessage(
                "Gboard などを使いながら声で書き込むには、ユーザー補助の「Haas-ja 直接入力」をオンにします。\n\n" +
                    "録音操作の後、挿入先を確認するため、選択中の文字と前後の短い範囲を端末内で読み取ります。入力内容は保存・送信しません。\n\n" +
                    "ホームでオフにするとコピーに切り替わります。許可自体を取り消すにはユーザー補助でオフにしてください。\n\n" +
                    "アクセスを拒否された場合は、提供元を信頼できるときだけ「アプリ情報」右上のメニューで「制限付き設定を許可」を選び、もう一度設定します。",
            )
            .setPositiveButton("ユーザー補助を開く") { _, _ ->
                openAccessibilityList()
            }
            .setNeutralButton("アプリ情報") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun chooseVisibility() {
        val prefs = voicePrefs
        val current = showOnlyWhileTyping
        MaterialAlertDialogBuilder(this)
            .setTitle("マイクの表示")
            .setSingleChoiceItems(arrayOf("キーボードを開いたときだけ", "常に表示"), if (current) 0 else 1) { dialog, index ->
                dialog.dismiss()
                prefs.edit().putBoolean(VoiceText.INPUT_ONLY, index == 0).apply()
                refresh()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun imeEnabled() = getSystemService(InputMethodManager::class.java)
        .enabledInputMethodList.any { it.packageName == packageName }

    private fun showUpdate() {
        val offer = if (AppUpdates.settings(this).notices) AppUpdates.available(this) else null
        findViewById<TextView>(R.id.updateBanner).apply {
            visibility = if (offer == null) View.GONE else View.VISIBLE
            if (offer != null) text = getString(R.string.updates_banner, offer.versionName)
        }
    }

    private fun refresh() {
        if (isDestroyed) return
        val running = FloatingVoiceService.isRunning
        val ready = HaasEngine.isLoaded
        val setup = ModelSetup.shared.status
        val modelBusy = setup.busy
        val modelError = setup.label
        hasDirect = HaasAccessibilityService.instance != null
        toggle.isChecked = running
        toggle.isEnabled = running || ready
        mic.isEnabled = ready && memo != Memo.PROCESSING
        mic.alpha = if (mic.isEnabled) 1f else .6f
        findViewById<SignalBackdrop>(R.id.heroCard).running = running
        findViewById<TextView>(R.id.floatSubtitle).text = when {
            !ready -> "モデルを準備すると使えます"
            !running -> "オンにすると他のアプリで使えます"
            showOnlyWhileTyping -> "キーボードを開くと波形が現れます"
            else -> getString(R.string.under_mic)
        }
        val directEnabled = hasDirect && voicePrefs.getBoolean(VoiceText.DIRECT_INPUT, true)
        syncingDirect = true
        findViewById<MaterialSwitch>(R.id.directToggle).isChecked = directEnabled
        syncingDirect = false
        findViewById<TextView>(R.id.holdTip).text = when {
            !ready -> "録音と音声認識は端末内で行います"
            Build.VERSION.SDK_INT < 33 -> "話した後に「コピーする」をタップ"
            !directEnabled -> "コピーのみ · 下の「直接入力」で切り替え"
            else -> getString(R.string.hero_desc)
        }
        findViewById<TextView>(R.id.visibilityBtn).text = if (showOnlyWhileTyping) "入力中だけ表示" else "常に表示"
        findViewById<TextView>(R.id.directStatus).apply {
            text = when {
                !hasDirect -> "コピーのみ · ユーザー補助を開く"
                !directEnabled -> "コピーのみ · 許可済み"
                !running -> "オン · フロートは停止中"
                else -> "オン · 入力欄に書き込みます"
            }
            setTextColor(getColor(if (directEnabled) R.color.haas_mint else R.color.haas_muted))
        }
        findViewById<TextView>(R.id.imeStatus).text = if (imeEnabled()) "切り替え" else "設定する"
        showWordCount()
        findViewById<TextView>(R.id.engineLabel).text = when {
            ready -> "Haas-ja   ·   日本語   ·   オフライン"
            modelBusy -> "認識モデルを準備中"
            else -> "認識モデルが必要です"
        }
        findViewById<View>(R.id.readyDot).alpha = if (ready) 1f else .3f
        findViewById<View>(R.id.modelPanel).isVisible = !ready && (!modelBusy || modelError != null)
        findViewById<View>(R.id.modelActions).isVisible = !modelBusy
        findViewById<ProgressBar>(R.id.modelProgress).apply {
            isVisible = modelBusy
            progress = setup.progress
        }
        findViewById<TextView>(R.id.modelStatus).text = when {
            modelBusy && modelError != null -> "$modelError　${setup.progress}%"
            else -> modelError ?: "日本語の認識モデルを準備します（166.5 MiB）"
        }
        updateMemoActions()
    }

    private fun importModel(uri: Uri?) {
        if (uri != null) ModelSetup.shared.import(applicationContext, uri)
    }

    private fun showWordCount() {
        val count = VoiceText.words(this).size
        findViewById<TextView>(R.id.wordsStatus).text = if (count == 0) "追加する" else "個人 $count 件"
        val packs = WordPack.entries.filterNot { it.bundled }
        val installed = packs.count { voicePrefs.contains(it.key) }
        findViewById<TextView>(R.id.packCount).text = getString(R.string.pack_count, installed, packs.size)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindMic() {
        mic.setOnClickListener {
            when (memo) {
                Memo.IDLE -> if (requireMic(MicAction.MEMO)) beginMemo()
                Memo.RECORDING -> session.finish()
                Memo.PROCESSING -> Unit
            }
        }
        var started = false
        mic.setOnTouchListener { button, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    started = memo == Memo.IDLE
                    if (started) button.performClick()
                }
                MotionEvent.ACTION_UP -> {
                    if (memo == Memo.RECORDING && (!started || event.eventTime - event.downTime >= MicPress.HOLD_MS)) {
                        button.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (started) cancelMemo()
            }
            true
        }
    }

    private fun editorState() = EditorState(editor.text.toString(), editor.selectionStart, editor.selectionEnd)

    private fun beginMemo() {
        if (!HaasEngine.isLoaded || memo != Memo.IDLE || !session.start()) return
        lastSecond = -1
        memoTarget = editorState()
        renderMemo(Memo.RECORDING)
    }

    private fun finishMemo(raw: String) {
        val target = memoTarget
        val text = VoiceText.format(this, raw)
        renderMemo(Memo.IDLE)
        if (text.isBlank()) return
        if (target != null && target == editorState() && target.replaced(text) != null) {
            editor.text.replace(target.from, target.to, text)
            editor.setSelection(target.from + text.length)
        } else {
            Snackbar.make(editor, "入力位置が変わりました", Snackbar.LENGTH_LONG)
                .setAction("コピー") { VoiceText.copy(this, text) }.show()
        }
    }

    private fun cancelMemo() {
        session.cancel()
        renderMemo(Memo.IDLE)
    }

    private fun renderMemo(next: Memo, error: String? = null) {
        memo = next
        mic.keepScreenOn = next != Memo.IDLE
        if (next == Memo.IDLE) memoTarget = null
        val recording = next == Memo.RECORDING
        wave.isVisible = recording
        wave.reset()
        subtitle.isVisible = !recording
        subtitle.text = error ?: if (next == Memo.PROCESSING) "文字に変換中" else getString(R.string.local)
        subtitle.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (error == null && next == Memo.IDLE) R.drawable.ic_lock_small else 0, 0, 0, 0,
        )
        findViewById<View>(R.id.cancelBtn).isVisible = next != Memo.IDLE
        mic.text = when (next) {
            Memo.IDLE -> getString(R.string.talk)
            Memo.RECORDING -> "0:00"
            Memo.PROCESSING -> "変換中"
        }
        mic.contentDescription = if (recording) "録音を確定" else mic.text
        mic.setBackgroundResource(if (recording) R.drawable.bg_record else R.drawable.bg_accent)
        mic.setCompoundDrawablesRelativeWithIntrinsicBounds(if (recording) R.drawable.ic_stop else R.drawable.ic_mic, 0, 0, 0)
        refresh()
    }

    private fun updateMemoActions() {
        val enabled = editor.text.isNotEmpty() && memo == Memo.IDLE
        for (id in intArrayOf(R.id.copyBtn, R.id.clearBtn)) {
            findViewById<View>(id).apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else .38f
            }
        }
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
