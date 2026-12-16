package com.studioyebisu.haasandroid

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

class UpdateActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var notices: MaterialSwitch
    private lateinit var checkNow: TextView
    private var busy = false
    private var operation: AtomicBoolean? = null
    private var message: String? = null
    private var binding = false
    private val updateListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppUpdates.CHECKED && !busy) {
            message = null
            render()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_update)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.updatePage)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        status = findViewById(R.id.updateStatus)
        notices = findViewById(R.id.updateNotices)
        checkNow = findViewById(R.id.updateCheck)
        findViewById<TextView>(R.id.updateVersion).text = getString(R.string.updates_version, BuildConfig.VERSION_NAME)
        findViewById<View>(R.id.updateBack).setOnClickListener { finish() }
        findViewById<View>(R.id.updateRepository).setOnClickListener {
            open(Intent(Intent.ACTION_VIEW, Uri.parse(ReleasePolicy.SITE)).addCategory(Intent.CATEGORY_BROWSABLE))
        }
        findViewById<View>(R.id.updateLicenses).setOnClickListener { showLicenses() }
        notices.isSaveEnabled = false
        notices.isEnabled = !BuildConfig.DEBUG
        notices.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            message = if (AppUpdates.setNotices(applicationContext, checked)) null
                else "定期確認を予約できません。「今すぐ確認」をお使いください。"
            render()
        }
        findViewById<View>(R.id.updateNotifications).setOnClickListener {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    override fun onResume() {
        super.onResume()
        AppUpdates.preferences(this).registerOnSharedPreferenceChangeListener(updateListener)
        render()
    }

    override fun onPause() {
        AppUpdates.preferences(this).unregisterOnSharedPreferenceChangeListener(updateListener)
        super.onPause()
    }

    override fun onDestroy() {
        operation?.set(true)
        super.onDestroy()
    }

    private fun render() {
        val options = AppUpdates.settings(this)
        binding = true
        notices.isChecked = options.notices
        binding = false
        val release = AppUpdates.available(this)
        val last = AppUpdates.preferences(this).getLong(AppUpdates.CHECKED, 0L)
        val checked = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last))
        status.text = when {
            busy -> "更新を確認しています…"
            AppUpdates.suspended(this) -> "現在、配布を停止しています\n確認日時　$checked"
            message != null -> message
            release != null -> "新しいバージョンがあります\n${BuildConfig.VERSION_NAME} → ${release.versionName}\nブラウザで取得し、開いたAPKで「更新」を選びます。"
            last > 0L -> "新しい版の案内はありません\n確認日時　$checked"
            else -> "更新を確認できます"
        }
        checkNow.isEnabled = !busy
        checkNow.text = when {
            busy -> "確認中…"
            release != null -> getString(R.string.updates_download, release.versionName, release.size / 1_000_000.0)
            else -> getString(R.string.updates_check)
        }
        checkNow.setOnClickListener { checkOffer(release) }
        checkNow.alpha = if (busy) .6f else 1f
        val notifications = AppUpdates.notificationsEnabled(this)
        findViewById<View>(R.id.updateNotifications).isVisible = options.notices && !notifications
        findViewById<TextView>(R.id.updateDescription).text = when {
            BuildConfig.DEBUG -> "開発版のため、手動でのみ確認できます。"
            !options.notices -> "定期確認はオフです。「今すぐ確認」で更新を探せます。"
            else -> buildString {
                append("1日1回を目安に、端末を使っていない間に従量制でない回線で確認します。再起動後はアプリを開くと再開します。")
                if (!notifications) append("\n端末の通知がオフのため、アプリ内でお知らせします。")
            }
        }
    }

    private fun showLicenses() {
        val entries = listOf(
            "Haas Voice と Apache 2.0" to "Terms.txt",
            "音声認識モデルと出典" to "model.txt",
            "Android ライブラリ" to "android.txt",
            "Rust ライブラリ" to "rust.txt",
            "Apache License 2.0 全文" to "Apache-2.0.txt",
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.updates_licenses)
            .setItems(entries.map { it.first }.toTypedArray()) { _, index ->
                val (title, file) = entries[index]
                val body = assets.open(file).bufferedReader().use { it.readText() }
                MaterialAlertDialogBuilder(this)
                    .setTitle(title)
                    .setMessage(body)
                    .setPositiveButton("閉じる", null)
                    .show()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun checkOffer(requested: AppRelease?) {
        if (busy) return
        val context = applicationContext
        val stop = AtomicBoolean()
        operation = stop
        busy = true
        message = null
        render()
        AppUpdates.io.execute {
            val result = try {
                AppUpdates.check(context, stop::get)
                null
            } catch (_: Exception) {
                "更新を確認できませんでした。通信状況を確認して、もう一度お試しください。"
            }
            runOnUiThread {
                if (!stop.get() && operation === stop) {
                    operation = null
                    busy = false
                    message = result
                    if (requested != null && result == null && requested == AppUpdates.available(this) &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    ) {
                        val url = "https://github.com/yebisu0529-ship-it/Haas-Voice/releases/download/v${requested.versionName}/Haas-Voice-Android.apk"
                        open(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                        return@runOnUiThread
                    }
                    render()
                }
            }
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message = "この端末では画面を開けません。"
        } catch (_: SecurityException) {
            message = "Android の設定で操作が制限されています。"
        }
        render()
    }
}
