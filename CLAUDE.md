# プロジェクト概要・構成（Haas-Voice_fg）
- **ディレクトリ構成**: 実際のソースコードはすべて `source/` 配下に格納されている。
  - **Android アプリ本体**: `source/android/`（Kotlin / Gradle、パッケージ: `com.studioyebisu.haasandroid`）
  - **Rust 推論エンジン**: `source/crates/haas-core`、`source/crates/haas-jni`
- **検証環境**: ローカル環境では Gradle ビルドを実行しない。GitHub Actions 上でビルドを行うため、**一発でコンパイルが通る正確なコード**を出力すること。

## 1. 実装前の事前確認（推測・捏造の絶対禁止）
- **ディレクトリ境界とパスの意識**: Kotlin コードの編集・検索は必ず `source/android/app/src/` 配下を対象とすること。Rust 側（`source/crates/haas-jni`）との連携部分を触る場合は、必ず JNI インターフェース（`HaasEngine` 等）のシグネチャを `Read` で確認してから実装すること。
- **既存実装の読み込み**: クラス、メソッド、プロパティを呼び出す際は推測で書かず、必ず対象ファイルおよび呼び出し先の定義ファイルを `Read` または `Grep` で確認してからコードを書くこと。
- **依存関係の確認**: 外部ライブラリや新しい API を使う前に、`source/android/` 配下の `build.gradle.kts`（または `libs.versions.toml`）を確認し、導入済みの依存関係の範囲内で書くこと。
- **配送フローの確認**: 音声認識結果の入力配送（Service / AccessibilityService / IME / Receiver / Tile 各経路）を変更・修正する際は、必ず `docs/delivery-flow.md` を確認してから実装すること。

## 2. import 文の徹底管理（最重要）
- **先頭行の確認**: `.kt` ファイルを編集する際は、必ずファイルの 1行目〜60行目付近を読み込み、既存の `package` と `import` ブロックを把握すること。
- **差分編集（Edit）の徹底**: 既存ファイルの修正は、ファイル全体の上書き（Write）ではなく、必要な箇所だけの差分編集（Edit）を行い、既存の `import` やコードを誤って消去しないこと。
- **import 追加のセット実行**: 新しいクラス、関数、定数、拡張関数、Android標準クラス（`android.util.Log` 等）を使用した場合は、コード本体の変更と同時に、必ずファイル先頭の `import` ブロックへ追加すること。

## 3. Android IME / AccessibilityService / Kotlin 特有のエラー対策
- **スコープとレシーバの厳密な確認**:
  - `HaasInputMethodService`（`InputMethodService` 継承）や `HaasAccessibilityService`（`AccessibilityService` 継承）の固有プロパティ・メソッド（`currentInputEditorInfo`, `currentInputConnection`, `rootInActiveWindow` 等）を、別の状態管理クラス（`DictationSession`, `ImeEmojiPaletteState`, `DirectEditor` 等）から直接参照しないこと。必要な場合は引数として明示的に渡すか、既存のコールバック・状態クラス経由でアクセスすること。
- **Null 安全（Null Safety）**:
  - `!!`（非Nullアサーション）の使用は原則禁止。`?.`、`?:`、`let` 等で安全に処理し、`Type mismatch` や `Nullable` エラーを防ぐこと。
- **同名別パッケージの混同禁止**:
  - `android.*` と `androidx.*` などの同名クラスを混同せず、プロジェクト内の既存ファイルと同じ `import` に統一すること。

## 4. GitHub Actions エラーログの修正ルール
- ユーザーからビルドエラーのログを渡された場合は、報告されている**すべてのエラー箇所（全ファイル・全行）**をリストアップし、1つも漏らさずに修正すること。
- 修正前に必ず該当ファイルの前後50行（およびファイル先頭の `import` ブロック）を `Read` で読み込み、周辺コードの型やるコープを確認してから修正すること。

## 5. 出力前のセルフレビュー（必須）
コードを編集し終えたら、ユーザーに完了を報告する前に以下の3点を必ず頭の中で（または出力内で）チェックすること。
1. 新しく追加・使用したすべてのシンボルに対応する `import` 文がファイル先頭に存在するか？
2. 呼び出しているメソッド・プロパティの引数型、戻り値型、Nullable（`?`）の有無が定義元と完全に一致しているか？
3. 編集によって既存の括弧 `{}` の閉じ忘れや構文エラーが発生していないか？
