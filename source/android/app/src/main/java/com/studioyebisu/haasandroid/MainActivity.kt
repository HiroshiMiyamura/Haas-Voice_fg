package com.studioyebisu.haasandroid

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.util.Log
import android.widget.RadioGroup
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
import com.google.android.material.radiobutton.MaterialRadioButton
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
    private var serviceConnected = false
    private var syncingDirect = false
    private var lastSecond = -1
    @Volatile private var tapCount = 0
    private var disabledMic = false
    private val connectionChanged: () -> Unit = {
        if ((HaasAccessibilityService.instance != null) != serviceConnected) refresh()
    }
    private val accessibilityObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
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
        AppUpdates.initialize(this)
        if (BuildConfig.PLAY_STORE) {
            findViewById<TextView>(R.id.openUpdates).apply {
                text = "更新・応援"
                contentDescription = "Google Play の更新・応援テーマ・プライバシー"
            }
        }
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
        bindModelChoices()
        findViewById<View>(R.id.downloadBtn).setOnClickListener { useChosenModel() }
        findViewById<View>(R.id.pickFileBtn).setOnClickListener { pickModelFile() }
        findViewById<View>(R.id.modelRow).setOnClickListener { ModelDialog(this, ::pickModelFile).show() }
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
            val mode = currentDirectMode()
            if (enabled && (!serviceConnected || !voicePrefs.getBoolean(VoiceText.DIRECT_CONSENT, false))) {
                refresh()
                showDirectSettings()
                return@setOnCheckedChangeListener
            }
            voicePrefs.edit().putBoolean(VoiceText.DIRECT_INPUT, enabled).apply()
            refresh()
            if (!enabled && mode.osPermissionEnabled) {
                Snackbar.make(editor, "アプリ内のみオフです。決済アプリ等で使うにはOSのユーザー補助も無効化します", Snackbar.LENGTH_LONG)
                    .setAction("Haasを無効化") { disableHaasAccessibility() }
                    .show()
            }
        }
        val supportsDirect = Build.VERSION.SDK_INT >= 33
        findViewById<View>(R.id.a11ySettingsBtn).apply {
            isVisible = supportsDirect
            setOnClickListener { direct.performClick() }
        }
        findViewById<View>(R.id.directHelp).apply {
            isVisible = supportsDirect
            setOnClickListener { showDirectSettings() }
        }
        findViewById<View>(R.id.directDivider).isVisible = supportsDirect
        findViewById<MaterialSwitch>(R.id.fillerRemovalToggle).setOnCheckedChangeListener { _, enabled ->
            voicePrefs.edit().putBoolean(VoiceText.FLOATING_FILLER_REMOVAL, enabled).apply()
        }
        findViewById<View>(R.id.fillerMgmtBtn).setOnClickListener { showFillerWordManagement() }
        findViewById<View>(R.id.imePickerBtn).setOnClickListener { showImeGuide() }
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
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            accessibilityObserver,
        )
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
        contentResolver.unregisterContentObserver(accessibilityObserver)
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

    private fun osSettingEnabled(): Boolean = try {
        isAccessibilityServiceListed(
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            packageName,
            HaasAccessibilityService::class.java.name,
        )
    } catch (_: SecurityException) {
        false
    }

    private fun currentDirectMode() = directAccessMode(
        serviceConnected = HaasAccessibilityService.instance != null,
        settingEnabled = Build.VERSION.SDK_INT >= 33 && osSettingEnabled(),
        consent = voicePrefs.getBoolean(VoiceText.DIRECT_CONSENT, false),
        inAppEnabled = voicePrefs.getBoolean(VoiceText.DIRECT_INPUT, false),
    )

    private fun disableHaasAccessibility() {
        voicePrefs.edit().putBoolean(VoiceText.DIRECT_INPUT, false).apply()
        when (resolveDisableAction(currentDirectMode(), HaasAccessibilityService::disableForUser)) {
            DirectDisableAction.ALREADY_OFF -> {
                refresh()
                message("Haasのユーザー補助はすでにオフです")
            }
            DirectDisableAction.DISABLE_SELF -> {
                refresh()
                Snackbar.make(editor, "Haasのユーザー補助をオフにしました", Snackbar.LENGTH_LONG)
                    .setAction("音声キーボード") { showImeGuide() }
                    .show()
                window.decorView.postDelayed({
                    if (!isFinishing && !isDestroyed && currentDirectMode().osPermissionEnabled) {
                        refresh()
                        openDirectSettings()
                        message("「Haas-ja 直接入力」をオフにしてください")
                    }
                }, 450)
            }
            DirectDisableAction.OPEN_HAAS_SETTINGS -> {
                refresh()
                openDirectSettings()
                message("「Haas-ja 直接入力」をオフにしてください")
            }
        }
    }

    private fun openImeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            message("端末の設定からキーボード設定を開いてください")
        }
    }

    private fun handleDirectAction(action: DirectDialogAction) {
        when (action) {
            DirectDialogAction.CONSENT_AND_ENABLE -> {
                val connected = HaasAccessibilityService.instance != null
                voicePrefs.edit().putBoolean(VoiceText.DIRECT_CONSENT, true)
                    .putBoolean(VoiceText.DIRECT_INPUT, true).apply()
                refresh()
                if (!connected) openDirectSettings()
            }
            DirectDialogAction.DISABLE_HAAS_ACCESSIBILITY -> disableHaasAccessibility()
            DirectDialogAction.OPEN_HAAS_OS_SETTINGS -> openDirectSettings()
            DirectDialogAction.OPEN_APP_DETAILS -> startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            )
            DirectDialogAction.DECLINE_CONSENT -> {
                voicePrefs.edit().putBoolean(VoiceText.DIRECT_CONSENT, false)
                    .putBoolean(VoiceText.DIRECT_INPUT, false).apply()
                refresh()
            }
            DirectDialogAction.CLOSE -> Unit
        }
    }

    private fun showDirectSettings() {
        if (Build.VERSION.SDK_INT < 33) return
        val spec = directDialogSpec(currentDirectMode())
        MaterialAlertDialogBuilder(this)
            .setTitle(spec.title)
            .setMessage(spec.message)
            .setPositiveButton(spec.positive.label) { _, _ -> handleDirectAction(spec.positive.action) }
            .setNeutralButton(spec.neutral.label) { _, _ -> handleDirectAction(spec.neutral.action) }
            .setNegativeButton(spec.negative.label) { _, _ -> handleDirectAction(spec.negative.action) }
            .show()
    }

    private fun handleImeAction(action: ImeDialogAction) {
        when (action) {
            ImeDialogAction.SHOW_IME_PICKER -> getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            ImeDialogAction.OPEN_IME_SETTINGS -> openImeSettings()
            ImeDialogAction.CLOSE -> Unit
        }
    }

    private fun showImeGuide() {
        val spec = imeGuideDialogSpec(imeEnabled())
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(spec.title)
            .setMessage(spec.message)
            .setPositiveButton(spec.positive.label) { _, _ -> handleImeAction(spec.positive.action) }
            .setNegativeButton(spec.negative.label) { _, _ -> handleImeAction(spec.negative.action) }
        if (spec.neutral != null) {
            dialog.setNeutralButton(spec.neutral.label) { _, _ -> handleImeAction(spec.neutral.action) }
        }
        dialog.show()
    }

    private fun showFillerWordManagement() {
        val custom = VoiceText.fillerWords(this).toMutableList()
        val padding = (24 * resources.displayMetrics.density).toInt()

        // Build the list content: "未登録" message or actual words
        val messages = if (custom.isEmpty()) {
            arrayOf<String>(getString(R.string.filler_mgmt_empty))
        } else {
            custom.toTypedArray()
        }

        // Create a ListView to show the registered custom fillers
        val listView = ListView(this).apply {
            setPadding(padding, padding / 2, padding, 0)
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, messages)
            if (custom.isNotEmpty()) {
                onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                    // Confirmation dialog before delete
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("このワードを削除しますか？")
                        .setMessage(custom[position])
                        .setNegativeButton("キャンセル", null)
                        .setPositiveButton("削除") { _, _ ->
                            custom.removeAt(position)
                            VoiceText.saveFillerWords(this@MainActivity, custom)
                            showFillerWordManagement() // Refresh
                        }
                        .show()
                }
            }
        }

        // Build the dialog with list + buttons
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.filler_mgmt_title))
            .setView(listView)
            .setPositiveButton(getString(R.string.filler_mgmt_add)) { _, _ ->
                // Add dialog
                val et = EditText(this).apply {
                    hint = getString(R.string.filler_mgmt_source_hint)
                    setSingleLine(true)
                }
                val inputLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = (24 * resources.displayMetrics.density).toInt()
                    setPadding(pad, pad / 2, pad, 0)
                    addView(et)
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.filler_mgmt_add))
                    .setView(inputLayout)
                    .setNegativeButton("キャンセル", null)
                    .setPositiveButton("追加") { _, _ ->
                        val from = et.text.toString().trim()
                        if (from.isEmpty()) {
                            et.error = getString(R.string.filler_mgmt_error_empty)
                        } else if (custom.contains(from)) {
                            et.error = getString(R.string.filler_mgmt_error_duplicate)
                        } else {
                            custom.add(from)
                            VoiceText.saveFillerWords(this, custom)
                            showFillerWordManagement()
                        }
                    }
                    .show()
            }
            .setNeutralButton("デフォルト一覧") { _, _ ->
                val defaults = listOf("えーと", "えっと", "えー", "あのー", "あのう", "あー", "うーん", "うんー", "んー", "まあ", "まぁ", "あの、", "あのー、", "あのう、")
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.filler_mgmt_default_title))
                    .setItems(defaults.toTypedArray()) { _, _ -> }
                    .setPositiveButton("閉じる", null)
                    .show()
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
        val loaded = HaasEngine.loadedVariant
        val ready = loaded != null
        val setup = ModelSetup.shared.status
        val modelBusy = setup.busy
        val modelError = setup.label
        serviceConnected = HaasAccessibilityService.instance != null
        val directMode = currentDirectMode()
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
        val directEnabled = directMode.switchChecked
        syncingDirect = true
        findViewById<MaterialSwitch>(R.id.directToggle).isChecked = directEnabled
        syncingDirect = false
        findViewById<MaterialSwitch>(R.id.fillerRemovalToggle).isChecked =
            voicePrefs.getBoolean(VoiceText.FLOATING_FILLER_REMOVAL, false)
        findViewById<TextView>(R.id.holdTip).text = when {
            !ready -> "録音と音声認識は端末内で行います"
            Build.VERSION.SDK_INT < 33 -> "話した後に「コピーする」をタップ"
            else -> directMode.heroHint() ?: getString(R.string.hero_desc)
        }
        findViewById<TextView>(R.id.visibilityBtn).text = if (showOnlyWhileTyping) "入力中だけ表示" else "常に表示"
        findViewById<TextView>(R.id.directStatus).apply {
            text = directMode.statusText(running)
            setTextColor(getColor(if (directEnabled) R.color.haas_mint else R.color.haas_muted))
        }
        findViewById<TextView>(R.id.directHelp).text = directMode.helpLabel()
        val hasIme = imeEnabled()
        findViewById<TextView>(R.id.imeStatus).text = if (hasIme) "切り替え" else "設定する"
        findViewById<TextView>(R.id.imeSubtitle).text = if (hasIme) {
            getString(R.string.home_imeSubtitle)
        } else {
            "ユーザー補助不要 · 制限されるアプリと併用可"
        }
        showWordCount()
        findViewById<TextView>(R.id.engineLabel).text = when {
            loaded != null -> "Haas-ja ${loaded.title}   ·   日本語   ·   オフライン"
            modelBusy -> "認識モデルを準備中"
            else -> "認識モデルが必要です"
        }
        findViewById<View>(R.id.readyDot).alpha = if (ready) 1f else .3f
        val setupText = when {
            modelError == null -> if (modelBusy) "認識モデルを準備中" else null
            modelBusy && setup.progress > 0 -> "$modelError　${setup.progress}%"
            else -> modelError
        }
        val panel = !ready && (!modelBusy || modelError != null)
        findViewById<View>(R.id.modelPanel).isVisible = panel
        findViewById<View>(R.id.modelChoices).isVisible = !modelBusy
        findViewById<View>(R.id.modelActions).isVisible = !modelBusy
        findViewById<ProgressBar>(R.id.modelProgress).apply {
            isVisible = modelBusy
            isIndeterminate = setup.progress == 0
            progress = setup.progress
        }
        findViewById<TextView>(R.id.modelStatus).text =
            setupText ?: "日本語の認識モデルを容量と精度で選んでください。あとから切り替えられます"
        if (panel) renderModelChoices()
        findViewById<TextView>(R.id.modelSubtitle).text =
            setupText ?: loaded?.let { "${it.title} · ${it.facts}" } ?: "未設定"
        findViewById<TextView>(R.id.modelRowStatus).text = if (ready) "変更" else "選ぶ"
        updateMemoActions()
    }

    private fun bindModelChoices() {
        val group = findViewById<RadioGroup>(R.id.modelChoices)
        val density = resources.displayMetrics.density
        for (variant in ModelVariant.downloads) {
            group.addView(MaterialRadioButton(this).apply {
                id = View.generateViewId()
                tag = variant
                minHeight = (48 * density).toInt()
                setPaddingRelative(paddingStart + (6 * density).toInt(), (6 * density).toInt(), 0, (6 * density).toInt())
                setTextColor(getColor(R.color.haas_white))
                textSize = 15f
            })
        }
        group.check(group.getChildAt(0).id)
        group.setOnCheckedChangeListener { _, _ -> refresh() }
    }

    private fun chosenModel(): ModelVariant {
        val group = findViewById<RadioGroup>(R.id.modelChoices)
        return group.findViewById<View>(group.checkedRadioButtonId)?.tag as? ModelVariant
            ?: ModelVariant.downloads.first()
    }

    private fun renderModelChoices() {
        val installed = HaasEngine.installedVariants(this)
        val group = findViewById<RadioGroup>(R.id.modelChoices)
        for (index in 0 until group.childCount) {
            val choice = group.getChildAt(index) as TextView
            val variant = choice.tag as ModelVariant
            choice.text = SpannableStringBuilder("${variant.title} · ${variant.pitch}").apply {
                val start = length
                append("\n").append(variant.facts)
                if (variant in installed) append(" · 取得済み")
                setSpan(ForegroundColorSpan(getColor(R.color.haas_muted)), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(RelativeSizeSpan(.87f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        findViewById<TextView>(R.id.downloadBtn).text =
            if (chosenModel() in installed) "このモデルを使う" else getString(R.string.download)
    }

    private fun useChosenModel() {
        val variant = chosenModel()
        val setup = ModelSetup.shared
        val started = if (variant in HaasEngine.installedVariants(this)) {
            setup.switch(this, variant)
        } else {
            setup.download(this, variant)
        }
        if (!started) message("別のモデルを準備中です")
    }

    private fun pickModelFile() {
        if (ModelSetup.shared.status.busy) message("別のモデルを準備中です") else pickFile.launch(arrayOf("*/*"))
    }

    private fun importModel(uri: Uri) {
        if (!ModelSetup.shared.import(applicationContext, uri)) message("別のモデルを準備中です")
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
