# 音声確定〜テキスト反映の配送フロー

## 全体フロー図

```
音声認識エンジン (haas-core)
  │
  │ onResult(raw: String)
  ├─────────────────────────────────────────────────────────────────────┐
  │                                                                     │
  ▼                                                                     ▼
HaasInputMethodService                                    FloatingVoiceService
  │                                                                     │
  │ commitVoice(raw)                                                    │ deliver(raw)
  │   • targetパッケージ解決                                             │ • FillerFilter.apply (設定ON時)
  │   • beginCommit(action)                                             │ • lastKnownPkg == "com.termux.x11" 判定
  │   ▼                                                                 ▼
  │ commitTextDirectly()                                          〔Termux:X11 経路〕
  │   ▼                                                                 │
  │ injectByCommit()                                          VoiceText.copy(text) — クリップボード格納
  │   (TERMUX_X11_INJECT_MODE=commit)                       │
  │   ▼                                                             triggerAutoPasteResult(text)
  │ connection.commitText(text) — IME に直接入力                   • クリップボード貼付
  │   • finishComposingText() 前の入力クリア                      • 失敗: commitTextViaRawLive
  │   • connection.commitText() 直接入力                           │
  │   • IME_STATUS_INSERTED (UI状態)                       State.Success (貼り付け完了) / State.Writing (クリップ表示のみ)

  │
  │   ▼                                                    〔通常アプリ 経路〕
  │ injectByClipboardPaste()                                │
  │   (TERMUX_X11_INJECT_MODE=clipboard_paste)              DirectEditor.insert(target, text, ...) — IME 直接入力
  │   ▼                                                             │
  │   既存クリップを保存                                        State.Copy (クリップ表示) / State.Success (貼り付け完了)
  │   • clipboard.setPrimaryClip()
  │   • connection.performContextMenuAction(paste)
  │   • 500ms後にクリップ復元

  ▼
HaasAccessibilityService (ClipboardPaste 経路)
  │
  │ trySendPasteViaAccessibility()
  │   • DirectEditor 経由でターゲット検出
  │   • ClipboardManager → paste
  │
  ▼
HaasAccessibilityService (Termux:X11 CommitTextFallback)
  │
  │ trySendTermuxX11CommitTextFallback()
  │   • EditorInfo から commitText 用パラメータ抽出
  │   • connection.commitText() 直接入力
  │
  ▼
HaasInputMethodService (IME 経路)
  │
  │ injectByClipboardPaste()
  │   • 既存クリップを保存
  │   • clipboard.setPrimaryClip()
  │   • connection.performContextMenuAction(paste)
  │   • 500ms後にクリップ復元
  │
  ▼
HaasInputMethodService (IME 経路)
  │
  │ injectByCommit()
  │   • finishComposingText() 前の入力クリア
  │   • connection.commitText() 直接入力
  │   • IME_STATUS_INSERTED (UI状態)
  │
  ▼
IME (InputConnection)
  │
  │ commitText() / performContextMenuAction(paste)
  │
  ▼
フォーカス中のアプリケーション (テキストフィールドに反映)
```

## 経路別フロー図

### 1. FloatingVoiceService 経路 ( FloatingMic ボタン)

```
[ユーザー] FloatingMicボタン押下
  │
  ▼
DictationSession.recognize()
  │
  ▼
FloatingVoiceService.deliver(raw: String)  (L319-385)
  │
  ├─ getCurrentActivePackage() → lastKnownPkg  (パッケージ解決)
  │   • null の場合: lastKnownPkg="null" / isTermuxX11=false として扱う
  │
  ├─ isTermuxX11 = (lastKnownPkg == "com.termux.x11")  (パッケージ名直接比較)
  │
  ├─ destination as? Destination.Editable → target  (対象エディタ解決)
  │   • target != null: 通常アプリ経路
  │   • target == null: クリップボード表示のみ
  │
  ├─ [Termux:X11 経路] (isTermuxX11 == true)
  │   │
  │   ├─ VoiceText.copy(this, text)  (クリップボード書き込み)
  │   │   • FLOATING_AUTO_PASTE_MODE == "clipboard_only" の場合でも書き込み
  │   │
  │   ├─ triggerAutoPasteResult(text)  (AutoPaste 実行)
  │   │   • HaasAccessibilityService.editing 確認
  │   │   • standardResult = trySendPasteViaAccessibility()
  │   │   • standardResult != "pasted" または Termux:X11:
  │   │       fallback = trySendTermuxX11CommitTextFallback()
  │   │   • 結果: "pasted" / "no_editing_target" / "commitTextViaRawLive_failed" / "failed"
  │   │
  │   ├─ success: State.Success (貼り付け完了)
  │   └─ failure: VoiceText.copy(this, text) → State.Writing (クリップボード表示のみ)
  │
  └─ [通常アプリ 経路] (isTermuxX11 == false)
      │
      ├─ DirectEditor.insert(target, text, ...)  (IME 直接入力)
      │   • target.owner.finishCommit(result) 呼び出し
      │   • result: Result.Inserted(Undo) / Result.Unconfirmed / Result.NotWritten
      │
      ├─ IME の commitText() による直接入力
      │
      ├─ State.Copy (クリップボード表示 — Toast + UI)
      └─ State.Success (貼り付け完了 — Toast + UI)
```

### 2. HaasInputMethodService 経路 (IME 入力)

```
[ユーザー] IME 上でマイクボタン押下
  │
  ▼
DictationSession.recognize()
  │
  ▼
HaasInputMethodService.commitVoice(raw: String)  (L497)
  │
  ├─ targetパッケージ解決 (editorInfo.packageName)
  │
  ├─ TERMUX_X11_INJECT_MODE による経路分岐
  │
  ├─ [commit 経路] (TERMUX_X11_INJECT_MODE=commit)
  │   │
  │   ├─ formatWithFiller(raw)  (フィラー除去)
  │   │   • FillerFilter.apply(raw)
  │   │   • 変更あり: "formatted=\"...\""/ 変更なし: "formatted is null/empty"
  │   │
  │   ├─ allowsNewline(editorInfo) →改行処理
  │   │
  │   └─ injectByCommit(connection, formatted, inputViewShown)
  │       │
  │       ├─ connection.finishComposingText()  (前の入力クリア)
  │       ├─ connection.commitText(text, 1)  (直接入力)
  │       └─ IME_STATUS_INSERTED (UI状態)
  │
  └─ [clipboard_paste 経路] (TERMUX_X11_INJECT_MODE=clipboard_paste)
      │
      ├─ formatWithFiller(raw)  (フィラー除去)
      │
      └─ injectByClipboardPaste(connection, formatted, inputViewShown)
          │
          ├─ 既存クリップを保存 (originalClip / originalItem)
          ├─ clipboard.setPrimaryClip(ClipData.newPlainText("haas_voice", text))
          ├─ connection.performContextMenuAction(android.R.id.paste)
          ├─ IME_STATUS_INSERTED (UI状態)
          └─ 500ms後にクリップ復元 (非同期)
```

### 3. HaasAccessibilityService 経路 (Accessibility 貼り付け)

```
[FloatingVoiceService.triggerAutoPaste / triggerAutoPasteResult]
  │
  ▼
HaasAccessibilityService.trySendPasteViaAccessibility()
  │
  ├─ DirectEditor 経由でターゲット検出
  │   • editing: boolean (編集対象が存在するか)
  │   • restricted: boolean (アクセス制限があるか)
  │
  ├─ ClipBoard.copyTextViaPaste(target, text)
  │   • ClipboardManager.getPrimaryClip().setPrimaryClip()
  │   • InputMethod.paste() (IME の paste 操作)
  │
  └─ 結果: "pasted" / "not_pasted" / "error: ..."
```

### 4. BroadcastReceiver 経路 (外部トリガー)

```
[BroadcastReceiver] (FloatingVoiceService.ACTION)
  │
  ▼
FloatingVoiceService.deliver() または recognize()
  (BroadcastReceiver のデータに raw 文字列があれば deliver する)
```

### 5. QuickSettingsTileService 経路

```
[QuickSettingsTile] (Android OS レベルのタイル)
  │
  ▼
FloatingVoiceService.onTileClick()  (タイル押下で状態切替)
  │
  └─ FloatingVoiceService.start/stop()
```

## 責任マッピング一覧

| 責務 | ファイル | 関数/場所 | 詳細 |
|------|---------|-----------|------|
| **targetパッケージ解決** | `FloatingVoiceService.kt` | `deliver()` (L327) | `getCurrentActivePackage()` で現在アクティブなパッケージを取得。null の場合は `isTermuxX11=false` として通常アプリ経路を仮定 |
| | `HaasInputMethodService.kt` | `commitVoice()` (L497) | `editorInfo.packageName` からパッケージ名取得 |
| **Termux:X11判定** | `FloatingVoiceService.kt` | `deliver()` (L329) | `lastKnownPkg == "com.termux.X11"` でパッケージ名直接比較（プリファレンス値を参照しない） |
| | | `triggerAutoPasteResult()` (L456) | `pasteTargetPkg == "com.termux.X11"` 同样 |
| | | `triggerAutoPaste()` (L408) | `pasteTargetPkg == "com.termux.X11"` 同样 |
| | `HaasInputMethodService.kt` | `commitVoice()` | `TERMUX_X11_INJECT_MODE` 設定値で経路判定 |
| **クリップボード書き込み** | `VoiceText.kt` | `VoiceText.copy(this, text)` (L172-178) | `ClipData.newPlainText("haas_voice", text)` でクリップボードに格納 |
| | `HaasInputMethodService.kt` | `injectByClipboardPaste()` (L729-759) | ClipboardManager 経由でクリップボード設定 + paste 操作 + 500ms後の復元 |
| | `ClipBoard.kt` | `ClipBoard.copyTextViaPaste()` | ClipboardManager.getPrimaryClip().setPrimaryClip() |
| **クリップボードクリア** | `FloatingVoiceService.kt` | 不要 (OneUI 対策) | クリップボードのクリア操作は行わない |
| **直接入力 (IME)** | `HaasInputMethodService.kt` | `injectByCommit()` (L713-727) | `connection.finishComposingText()` → `connection.commitText(text, 1)` |
| | `HaasAccessibilityService.kt` | `trySendTermuxX11CommitTextFallback()` | EditorInfo から commitText 用パラメータ抽出 |
| | `DirectEditor.kt` | `DirectEditor.insert()` (L272) | ターゲット検出 → Editor への文字列入力 |
| **直接入力 (ACTION_SET_TEXT)** | `FloatingVoiceService.kt` | `deliver()` (L375-378) | `target.owner.finishCommit(result)` 経由で IME 直接入力 |
| **AutoPaste** | `HaasAccessibilityService.kt` | `trySendPasteViaAccessibility()` | DirectEditor 経由でターゲット検出 → ClipboardManager → paste |
| | `FloatingVoiceService.kt` | `triggerAutoPaste()` (L405-450) | AutoPaste 実行（ログのみ、UI状態変更なし） |
| | | `triggerAutoPasteResult()` (L453-485) | AutoPaste 実行 + 結果文字列返却 |
| **フォールバック** | `HaasAccessibilityService.kt` | `trySendTermuxX11CommitTextFallback()` | paste 失敗時に commitText 経由で直接入力 |
| | `FloatingVoiceService.kt` | `deliver()` (L379-385) | Termux:X11 貼り付け失敗時 → `VoiceText.copy()` でクリップボード表示のみ |
| **UI状態** | `FloatingVoiceService.kt` | `deliver()` | `State.Copy` / `State.Success` の設定 |
| | | `render()` | クリップボード表示 / Toast / HaasDiag |
| | `HaasInputMethodService.kt` | `render()` | `IME_STATUS_INSERTED` 表示 |
| | | `injectByCommit()` / `injectByClipboardPaste()` | `render(R.string.ime_status_inserted)` |
| **Filler 除去** | `FillerFilter.kt` | `FillerFilter.apply(raw: String): String?` | ループ除去 (えーと、あのー、うーん など) |
| | `FloatingVoiceService.kt` | `deliver()` (L343-344) | `FLOATING_FILLER_REMOVAL` 設定で適用/非適用 |
| | `HaasInputMethodService.kt` | `formatWithFiller()` (L657) | 共通ヘルパー — FillerFilter 適用 → 改行処理 |
| **ログ出力** | `HaasDiag` (全域) | `Log.d("HaasDiag", ...)` | 各経路でデバッグログ出力 (パッケージ名 / 判定結果 / 入力結果など) |

## 定数・プリファレンス一覧

| 定数名 | ファイル | デフォルト値 | 用途 |
|--------|---------|-------------|------|
| `FLOATING_FILLER_REMOVAL` | `VoiceText.kt` | `false` | FloatingMic でのフィラー除去 ON/OFF |
| `FLOATING_AUTO_PASTE_MODE` | `VoiceText.kt` | `"clipboard_only"` | AutoPaste 動作モード |
| `TERMUX_X11_INJECT_MODE` | `VoiceText.kt` | `"commit"` | IME における Termux:X11 注入モード |

## シンプル状態遷移図

### FloatingVoiceService

```
[アイドル] → [認識中] (recognize)
                    │
                    ▼
              [結果取得] → deliver(raw)
                       │
                       ▼
            Termux:X11判定 & target判定
               │              │
    ┌──────────┘              └──────────┐
    ▼                                     ▼
[貼り付け実行]                    [通常アプリ: IME入力]
    │                                     │
    ▼                                     ▼
State.Success / State.Writing        State.Copy / State.Success
```

### HaasInputMethodService

```
[ユーザー操作] → commitVoice(raw)
                       │
                       ▼
            formatWithFiller(raw)
                       │
                       ▼
            injectByCommit / injectByClipboardPaste
                       │
                       ▼
            IME_STATUS_INSERTED → forceEndSession()
```

## 補足: null 値ハンドリング

| 場所 | null の場合の挙動 |
|------|-------------------|
| `getCurrentActivePackage()` | `lastKnownPkg = "null"`, `isTermuxX11 = false` として通常アプリ経路 |
| `destination as? Destination.Editable` | `target = null` → 貼り付け先なし → クリップボード表示のみ (State.Writing) |
| `formatted: String?` (FillerFilter 結果) | null/空文字列のとき `raw` 文字列をそのまま使用 |
| `originalItem: CharSequence?` (既存クリップ) | null のとき空文字列で復元 |
| `HaasAccessibilityService.instance` | null のとき AutoPaste 実行せず `"no_editing_target"` を返却 |
