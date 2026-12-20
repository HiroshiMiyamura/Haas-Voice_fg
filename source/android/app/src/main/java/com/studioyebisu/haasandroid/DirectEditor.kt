package com.studioyebisu.haasandroid

internal enum class DirectAccessMode {
    OS_OFF,
    UNBOUND_OS_ON,
    NEEDS_CONSENT_OS_ON,
    PAUSED_OS_ON,
    ACTIVE;

    val osPermissionEnabled get() = this != OS_OFF
    val switchChecked get() = this == ACTIVE
    val canDisableInApp get() = this == NEEDS_CONSENT_OS_ON || this == PAUSED_OS_ON || this == ACTIVE

    fun statusText(floatRunning: Boolean) = when (this) {
        OS_OFF -> "ユーザー補助オフ · コピーのみ"
        UNBOUND_OS_ON -> "コピーのみ · OSのユーザー補助がオン（設定を確認）"
        NEEDS_CONSENT_OS_ON -> "コピーのみ · OSのユーザー補助はオン（要確認）"
        PAUSED_OS_ON -> "一時オフ（コピー） · OSのユーザー補助はオンのまま"
        ACTIVE -> if (floatRunning) {
            "オン（OSユーザー補助オン） · 入力欄に書き込みます"
        } else {
            "オン（OSユーザー補助オン） · フロートは停止中"
        }
    }

    fun helpLabel() = if (osPermissionEnabled) {
        "Haasのユーザー補助を無効化・併用案内"
    } else {
        "ユーザー補助の設定・制限されるアプリとの併用"
    }

    fun heroHint() = when (this) {
        ACTIVE -> null
        OS_OFF -> "コピーのみ · ユーザー補助なしで音声キーボードも使えます"
        UNBOUND_OS_ON, NEEDS_CONSENT_OS_ON, PAUSED_OS_ON ->
            "コピーのみ · OSのユーザー補助はオンのままです"
    }
}

internal enum class DirectDisableAction {
    ALREADY_OFF,
    DISABLE_SELF,
    OPEN_HAAS_SETTINGS,
}

internal enum class DirectDialogAction {
    CONSENT_AND_ENABLE,
    DISABLE_HAAS_ACCESSIBILITY,
    OPEN_HAAS_OS_SETTINGS,
    OPEN_APP_DETAILS,
    DECLINE_CONSENT,
    CLOSE,
}

internal data class DirectDialogButton(val label: String, val action: DirectDialogAction)

internal data class DirectDialogSpec(
    val title: String,
    val message: String,
    val positive: DirectDialogButton,
    val neutral: DirectDialogButton,
    val negative: DirectDialogButton,
)

internal enum class ImeDialogAction {
    SHOW_IME_PICKER,
    OPEN_IME_SETTINGS,
    CLOSE,
}

internal data class ImeDialogButton(val label: String, val action: ImeDialogAction)

internal data class ImeDialogSpec(
    val title: String,
    val message: String,
    val positive: ImeDialogButton,
    val neutral: ImeDialogButton?,
    val negative: ImeDialogButton,
)

internal fun isAccessibilityServiceListed(
    enabledServices: String?,
    packageName: String,
    serviceClassName: String,
): Boolean {
    if (enabledServices.isNullOrBlank() || packageName.isBlank() || serviceClassName.isBlank()) return false
    return enabledServices.split(':').any { raw ->
        val entry = raw.trim()
        val slash = entry.indexOf('/')
        if (slash <= 0 || slash != entry.lastIndexOf('/')) {
            false
        } else {
            val pkg = entry.substring(0, slash)
            val cls = entry.substring(slash + 1)
            val resolvedClass = if (cls.startsWith(".")) pkg + cls else cls
            pkg == packageName && resolvedClass == serviceClassName
        }
    }
}

internal fun directAccessMode(
    serviceConnected: Boolean,
    settingEnabled: Boolean,
    consent: Boolean,
    inAppEnabled: Boolean,
): DirectAccessMode = when {
    !serviceConnected && !settingEnabled -> DirectAccessMode.OS_OFF
    !serviceConnected -> DirectAccessMode.UNBOUND_OS_ON
    !consent -> DirectAccessMode.NEEDS_CONSENT_OS_ON
    !directAllowed(consent, inAppEnabled) -> DirectAccessMode.PAUSED_OS_ON
    else -> DirectAccessMode.ACTIVE
}

internal fun resolveDisableAction(
    mode: DirectAccessMode,
    disableInService: () -> Boolean,
): DirectDisableAction {
    if (!mode.osPermissionEnabled) return DirectDisableAction.ALREADY_OFF
    if (mode.canDisableInApp && disableInService()) return DirectDisableAction.DISABLE_SELF
    return DirectDisableAction.OPEN_HAAS_SETTINGS
}

internal fun directDialogSpec(mode: DirectAccessMode): DirectDialogSpec = when (mode) {
    DirectAccessMode.OS_OFF, DirectAccessMode.NEEDS_CONSENT_OS_ON -> DirectDialogSpec(
        title = "いつものキーボードに直接入力",
        message = "ユーザー補助の「Haas-ja 直接入力」をオンにすると、Gboard などを使いながら、音声認識で得た文字を選択中の入力欄に書き込めます。\n\n" +
            "入力先のアプリの識別情報、入力欄の種類や設定、カーソルや選択範囲の位置を確認します。音声入力の操作時には、誤った場所への書き込みを防ぎ、挿入や取り消しを確認するため、選択中の文字とその前後の短い範囲を読み取ります。\n\n" +
            "音声認識と入力欄の確認は端末内で行います。読み取った入力欄の情報は処理中にメモリで扱い、Haas-ja では保存せず、外部にも送信しません。認識結果は入力先のアプリに渡します。コピーを選んだ場合は端末のクリップボードに入ります。\n\n" +
            "ホームのスイッチをオフにするとアプリ内ではコピーのみに切り替わりますが、Androidのユーザー補助の許可自体は残ります。PayPayなどの決済・金融アプリでは、配布元にかかわらずOSのユーザー補助が有効なままだと利用を制限される場合があります。その場合は「Haas-ja 直接入力」のユーザー補助自体をオフにしてください。\n\n" +
            "ユーザー補助をオフにしたままでも、ホームの「音声キーボード」（Haas-ja 音声入力）を使えばユーザー補助なしで音声・句読点・絵文字を入力でき、左端の切替キー1タップでGboardなど直前のキーボードに戻れます。\n\n" +
            "アクセスを拒否された場合は、提供元を信頼できるときだけ「アプリ情報」右上のメニューで「制限付き設定を許可」を選び、もう一度設定します。",
        positive = DirectDialogButton(
            if (mode == DirectAccessMode.OS_OFF) "同意して設定へ進む" else "同意して直接入力を使う",
            DirectDialogAction.CONSENT_AND_ENABLE,
        ),
        neutral = if (mode == DirectAccessMode.OS_OFF) {
            DirectDialogButton("アプリ情報", DirectDialogAction.OPEN_APP_DETAILS)
        } else {
            DirectDialogButton("Haasのユーザー補助を無効化", DirectDialogAction.DISABLE_HAAS_ACCESSIBILITY)
        },
        negative = DirectDialogButton("同意しない", DirectDialogAction.DECLINE_CONSENT),
    )
    DirectAccessMode.ACTIVE, DirectAccessMode.PAUSED_OS_ON, DirectAccessMode.UNBOUND_OS_ON -> {
        val current = when (mode) {
            DirectAccessMode.ACTIVE -> "現在：直接入力オン（OSのユーザー補助もオン）"
            DirectAccessMode.PAUSED_OS_ON -> "現在：アプリ内のみ一時オフ（OSのユーザー補助はオンのまま）"
            else -> "現在：OSのユーザー補助がオン（サービス未接続）"
        }
        DirectDialogSpec(
            title = "直接入力とユーザー補助の管理",
            message = "$current\n\n" +
                "・ホームのスイッチをオフ：Haasによる入力欄の確認と書き込みを止めてコピーのみにします。Androidのユーザー補助の許可自体は残るため、再度オンにするときに設定画面を開く必要はありません。\n\n" +
                "・Haasのユーザー補助を無効化：Androidのユーザー補助設定で「Haas-ja 直接入力」だけをオフにします（他のユーザー補助アプリは変わりません）。PayPayなどの決済・金融アプリでは、配布元にかかわらずOSのユーザー補助が有効なままだと利用できない場合があります。再度直接入力を使うときはAndroidの設定でオンにします。\n\n" +
                "ユーザー補助を無効化した後も、ホームの「音声キーボード」（Haas-ja 音声入力）を使えばユーザー補助なしで直接入力でき、左端の切替キー1タップでGboardなど直前のキーボードに戻れます。フロートマイクのコピー入力も使えます。\n\n" +
                "直接入力がオンの間は、入力先の識別情報・欄の種類・選択位置、および録音操作時の選択文字と前後の短い範囲を端末内のメモリだけで確認し、保存・外部送信はしません。",
            positive = DirectDialogButton("Haasのユーザー補助を無効化", DirectDialogAction.DISABLE_HAAS_ACCESSIBILITY),
            neutral = DirectDialogButton("OSの設定画面を開く", DirectDialogAction.OPEN_HAAS_OS_SETTINGS),
            negative = DirectDialogButton("閉じる", DirectDialogAction.CLOSE),
        )
    }
}

internal fun imeGuideDialogSpec(imeEnabled: Boolean): ImeDialogSpec = ImeDialogSpec(
    title = "音声キーボード（ユーザー補助なし）",
    message = "「Haas-ja 音声入力」はAndroidの標準キーボード（IME）として動作するため、ユーザー補助をオフにしたまま音声・句読点・改行・絵文字の入力と取り消しが使えます。決済アプリなどユーザー補助を制限するアプリを使う端末でも併用できます。\n\n" +
        "1. キーボード設定で「Haas-ja 音声入力」をオンにします。\n" +
        "2. 入力中に画面下のキーボード切替アイコン（またはGboardの地球儀キー・スペース長押し）から「Haas-ja 音声入力」に切り替えて話します。\n" +
        "3. 話し終えたら、Haasキーボード左端のキーボード切替キー1タップでGboardなど直前のキーボードに戻れます。",
    positive = if (imeEnabled) {
        ImeDialogButton("キーボードを切り替える", ImeDialogAction.SHOW_IME_PICKER)
    } else {
        ImeDialogButton("キーボード設定を開く", ImeDialogAction.OPEN_IME_SETTINGS)
    },
    neutral = if (imeEnabled) {
        ImeDialogButton("キーボード設定", ImeDialogAction.OPEN_IME_SETTINGS)
    } else {
        null
    },
    negative = ImeDialogButton("閉じる", ImeDialogAction.CLOSE),
)

internal class DirectEditor {
    data class Stamp(val session: Long, val revision: Long)
    private var session = 0L
    private var revision = 0L
    private var start = -1
    private var end = -1
    private var composing = false
    internal var packageName: String? = null
    var restricted = false
        private set
    val editing get() = packageName != null && !restricted
    val stamp get() = Stamp(session, revision)

    fun focus(name: String?, inputType: Int, options: Int, first: Int, last: Int) {
        clear()
        packageName = name?.takeIf { it.isNotBlank() }
        restricted = packageName == null || !allowsImeDictation(inputType, options)
        if (!restricted) {
            start = first
            end = last
        }
    }

    fun copyOnly(inputType: Int, options: Int) {
        clear()
        restricted = !allowsImeDictation(inputType, options)
    }

    fun clear() {
        session++
        revision++
        packageName = null
        start = -1
        end = -1
        composing = false
        restricted = false
    }

    fun selection(first: Int, last: Int, composingStart: Int, composingEnd: Int) {
        if (!editing) return
        val next = composingStart >= 0 && composingEnd > composingStart
        if (start != first || end != last || next != composing) revision++
        start = first
        end = last
        composing = next
    }

    fun accepts(name: String?, inputType: Int, options: Int) =
        editing && name == packageName && allowsImeDictation(inputType, options)

    fun canRead() = editing && !composing && validSelection(start, end)

    fun snapshot(text: CharSequence, offset: Int, first: Int, last: Int): ImeEditorSnapshot? {
        if (!canRead() || !validSelection(first, last)) return null
        val base = if (offset >= 0) offset else minOf(start, end) - minOf(first, last)
        if (base < 0 || base > Int.MAX_VALUE - text.length) return null
        val result = ImeEditorSnapshot.fromText(text, base, first, last) ?: return null
        if (result.start != minOf(start, end) || result.end != maxOf(start, end)) return null
        return result
    }

    companion object {
        const val MAX_SELECTION = 512

        fun validSelection(first: Int, last: Int) =
            first >= 0 && last >= 0 && maxOf(first, last) - minOf(first, last) <= MAX_SELECTION

        fun afterCommit(before: ImeEditorSnapshot, text: String): ImeEditorSnapshot {
            val cursor = before.start + text.length
            return ImeEditorSnapshot(cursor, cursor,
                (before.before + text).takeLast(ImeEditorSnapshot.CONTEXT_LENGTH), "", before.after)
        }
    }
}
