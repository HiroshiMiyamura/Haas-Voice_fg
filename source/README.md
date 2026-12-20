# Haas Voice for Android v0.3.6

Git タグは `v0.3.6` です。

初回は日本語の認識モデルを2つの版から選びます。容量を抑えるなら三値版 v1.5（168.05 MiB、文字誤り率 4.97%）、原版に近い認識精度を重視するなら4ビット版 v1.5（322.85 MiB、同 4.06%）です。文字誤り率は Google FLEURS 日本語 test 650件の verbatim 評価です。あとから「入力設定」の「認識モデル」で別の版を取得したり切り替えたりできます。切り替えに失敗した場合は直前のモデルを使い続けます。取得済みの版は削除しないため、以前の三値版 v1.0 もそのまま使えます。書き起こしは発話に忠実な `verbatim` モードだけです。言い直しを整える `intended` モード、話者フォーカス、バッファ付きストリーミングは、Hugging Face のモデルに同梱の Python 実装だけが対応します。

ホームの「直接入力」スイッチを初めてオンにすると、利用内容の確認後に Android のユーザー補助設定が開きます。「Haas-ja 直接入力」をオンにしてください。ホームでスイッチをオフにするとアプリ内ではコピーのみに切り替わりますが、Android のユーザー補助の許可自体は維持されます。PayPay などの決済・金融アプリでは、配布元にかかわらず OS のユーザー補助が有効なままだと利用を制限される場合があります。その場合は「直接入力」下の案内から「Haasのユーザー補助を無効化」を選ぶか、Android のユーザー補助設定で「Haas-ja 直接入力」をオフにしてください（他のユーザー補助アプリは変更しません）。前面アプリの監視や自動切り替えは行いません。ユーザー補助をオフにしたまま直接入力したい場合は、ホームの「音声キーボード」から「Haas-ja 音声入力」（標準 IME）を有効にすると、ユーザー補助なしで音声・句読点・絵文字を入力でき、左端の切替キー1タップで Gboard など直前のキーボードに戻れます。

ホーム上部の「更新」を開き、更新がある場合はバージョン番号付きのダウンロードボタンをタップします。アプリが更新情報を再確認した後、ブラウザで GitHub Releases から表示されたバージョンの APK を取得します。取得した APK を開いて「更新」を選びます。

「入力設定」の「辞書ダウンロード」から専門辞書を管理できます。通知からフロートを一時停止すると録音も取り消します。停止中の通知をタップすると録音せずに待機に戻ります。通知からの操作にはアプリの通知許可が必要です。

このディレクトリには Android アプリ、Rust 推論エンジン、JNI、PC 用 CLI、単体テスト、ビルドと検証に使うスクリプトを収録しています。`versionCode` は 36、パッケージ名は `com.studioyebisu.haasandroid` です。署名鍵、モデルの重み、QA 音源・検証用録音、検証用アプリ、開発履歴は含みません。

## ライセンス

公開版に含まれる Android アプリ、Rust 推論エンジン、JNI、PC 用 CLI、ビルド・検証ツールは **Apache License 2.0** で公開しています。利用、変更、再配布、商用利用ができます。

- [Apache License 2.0 全文](notices/Apache-2.0.txt) · [概要と権利表示](notices/Terms.txt)
- [Haas-ja-v1.5 の三値版・4ビット版と v1.0 三値版の出典・ライセンス](notices/model.txt)
- [Android / JVM のライセンス](notices/android.txt) · [Rust のライセンス](notices/rust.txt)

## 構成と処理の対応

- `android/` — Android アプリ本体（Kotlin / Gradle）と単体テスト
- `crates/haas-core/` — 三値・4ビットの重みをオンザフライで展開する Rust 推論エンジン
- `crates/haas-jni/` — Android 向け JNI ブリッジ（`libhaas_android.so`）
- `crates/haas-cli/` — PC / Android CLI 向けの音声認識コマンド（`haas-cli`）
- `notices/` — ライセンス全文、帰属表記、モデル出典、第三者ライセンス
- `tools/` — ネイティブビルド、APK 検証、配布 APK 比較スクリプト

| 確認したいこと | 該当する実装 |
| --- | --- |
| 要求する権限とサービス | [AndroidManifest.xml](android/app/src/main/AndroidManifest.xml) · [ユーザー補助の設定](android/app/src/main/res/xml/accessibility_service_config.xml) |
| フロートを押した時の処理とドラッグ判定 | [FloatingVoiceService](android/app/src/main/java/com/studioyebisu/haasandroid/FloatingVoiceService.kt) · [MicPress](android/app/src/main/java/com/studioyebisu/haasandroid/MicPress.kt) |
| キーボードが開いている間だけフロートを表示する処理 | [FloatingWindow](android/app/src/main/java/com/studioyebisu/haasandroid/FloatingWindow.kt) · [FloatVisibility](android/app/src/main/java/com/studioyebisu/haasandroid/FloatVisibility.kt) |
| マイクの開始・解放、録音中止 | [AudioCapture](android/app/src/main/java/com/studioyebisu/haasandroid/AudioCapture.kt) · [DictationSession](android/app/src/main/java/com/studioyebisu/haasandroid/DictationSession.kt) |
| 選択範囲とカーソル前後の照合、入力と取り消し | [HaasAccessibilityService](android/app/src/main/java/com/studioyebisu/haasandroid/HaasAccessibilityService.kt) · [DirectEditor](android/app/src/main/java/com/studioyebisu/haasandroid/DirectEditor.kt) · [機密欄の判定](android/app/src/main/java/com/studioyebisu/haasandroid/EditorState.kt) |
| 専用の音声キーボードとコピー | [HaasInputMethodService](android/app/src/main/java/com/studioyebisu/haasandroid/HaasInputMethodService.kt) · [VoiceText](android/app/src/main/java/com/studioyebisu/haasandroid/VoiceText.kt) |
| 絵文字の一覧と表示条件 | [ImeEmojiCatalog](android/app/src/main/java/com/studioyebisu/haasandroid/ImeEmojiCatalog.kt) · [ImeEmojiPaletteState](android/app/src/main/java/com/studioyebisu/haasandroid/ImeEmojiPaletteState.kt) |
| モデルの版、取得先、サイズと SHA-256 | [ModelVariant](android/app/src/main/java/com/studioyebisu/haasandroid/ModelVariant.kt) |
| モデルの取り込み、検証、切り替え | [ModelImport](android/app/src/main/java/com/studioyebisu/haasandroid/ModelImport.kt) · [ModelPolicy](android/app/src/main/java/com/studioyebisu/haasandroid/ModelPolicy.kt) · [HaasEngine](android/app/src/main/java/com/studioyebisu/haasandroid/HaasEngine.kt) |
| 専門辞書と任意ダウンロードの検証 | [TechDictionary](android/app/src/main/java/com/studioyebisu/haasandroid/TechDictionary.kt) · [標準辞書](android/app/src/main/assets/dictionaries) |
| 更新確認の通信先とタイミング | [ReleasePolicy](android/app/src/main/java/com/studioyebisu/haasandroid/ReleasePolicy.kt) · [ReleaseClient](android/app/src/main/java/com/studioyebisu/haasandroid/ReleaseClient.kt) · [AppUpdates](android/app/src/main/java/com/studioyebisu/haasandroid/AppUpdates.kt) |
| 端末内の音声認識と PC 用 CLI | [JNI](crates/haas-jni/src/lib.rs) · [Rust エンジン](crates/haas-core/src) · [三値・4ビット重みの展開](crates/haas-core/src/ternary.rs) · [CLI](crates/haas-cli/src/main.rs) |

追加辞書は「単語登録」→「専門辞書」で利用者が取得を選んだ場合にだけ raw.githubusercontent.com から読み込みます。取得先は [google-ime-dict](https://github.com/jiiiko000/google-ime-dict) の固定版です。照合と置換は端末内で行います。

開発・AI の標準辞書は APK に同梱しています。任意の追加辞書は利用者が選択したときだけ GitHub の [google-ime-dict](https://github.com/jiiiko000/google-ime-dict/tree/ca17b71ee0973cd2915e1c573d12e913bad7ee9c) から取得し、SHA-256 を照合します。個人辞書は送信しません。モデルの取得先は Hugging Face の [Haas-ja-v1.5-Ternary-4bit](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/tree/fcf26b08e09086a101995644c6d29cfc28cf9563) の固定版、更新情報の取得先は GitHub Pages の [release.json](https://yebisu0529-ship-it.github.io/Haas-Voice/release.json) です。更新確認は設定でオフにできます。v0.3.6 に APK の自己インストール機能はありません。録音、認識した文章、入力欄の内容をこれらの通信に含める実装はありません。コピー後のクリップボードや入力先のアプリによるデータの扱いは、それぞれの設定を確認してください。

## ソースの取得とビルド環境

対応する [v0.3.6 のソース](https://github.com/yebisu0529-ship-it/Haas-Voice/tree/v0.3.6/source) を使います。Git から取得する場合の例です。

```sh
git clone --branch v0.3.6 --depth 1 https://github.com/yebisu0529-ship-it/Haas-Voice.git
cd Haas-Voice/source
```

検証済みのビルド環境は Windows x64、JDK 17、Gradle 8.11.1、Android SDK Platform 35、Build Tools 35.0.1、NDK 27.3.13750724、Rust 1.100.1、Python 3.13 です。

- 環境変数 `ANDROID_HOME` に Android SDK、`ANDROID_NDK_HOME` に NDK のディレクトリを設定します。
- Gradle は別途インストールして `PATH` に追加してください。
- 初回ビルドでは依存関係のダウンロードに通信が必要です。ビルド自体に音声データや認識モデルは必要ありません。

## 未署名の APK をビルドする

以下を `source/` 直下で実行します。

```sh
rustup target add aarch64-linux-android
cargo test --locked --release --workspace
python tools/build_android_native.py
gradle -p android --no-daemon --max-workers=4 :app:assembleRelease :app:testReleaseUnitTest :app:lintRelease
python tools/verify_android.py release
python tools/test_compare_apk.py
```

- `cargo test` は、v1.5 の2つのモデルファイルと音声を読み込む照合テスト1件を既定で実行せず、`ignored` と表示します。そのモデルの重みと音声は公開ソースに含みません。
- `tools/build_android_native.py` は arm64-v8a 用の `libhaas_android.so` をビルドし、`android/app/src/main/jniLibs/arm64-v8a/libhaas_android.so` に配置します。Gradle がこのライブラリを APK に取り込みます。
- 未署名リリース APK の生成先は `android/app/build/outputs/apk/release/app-release-unsigned.apk` です。
- `tools/verify_android.py release` は権限一覧、ユーザー補助の設定、バックアップの除外、DEX、ネイティブライブラリ、同梱のライセンス・通知ファイルを確認します。

開発用のデバッグ APK を作る場合は、`tools/build_android_native.py` 実行後に以下を使用します。

```sh
gradle -p android :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
python tools/verify_android.py debug
```

PC 用 CLI だけをビルドして試す場合は、Hugging Face の [Haas-ja-v1.5-Ternary-4bit](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/tree/fcf26b08e09086a101995644c6d29cfc28cf9563) から `output/haas-ja-ternary.safetensors`（三値版）を取得し、16 kHz WAV を使って以下を実行します。

```sh
cargo build --locked --release -p haas-cli
./target/release/haas-cli --model haas-ja-ternary.safetensors --threads 8 audio.wav
```

4ビット版は `output/haas-ja-q4.safetensors` を取得し、`--model haas-ja-q4.safetensors` を指定します。CLI もアプリと同じく `verbatim` モードで書き起こします。

## 配布 APK と比較する

以下はインストールせずに行えます。[リリース](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/tag/v0.3.6) から取得した `Haas-Voice-Android.apk` をこのディレクトリに置き、Android SDK の Build Tools を `PATH` に追加します。

```sh
python -c "import hashlib, pathlib; print(hashlib.sha256(pathlib.Path('Haas-Voice-Android.apk').read_bytes()).hexdigest())"
apksigner verify --verbose --print-certs Haas-Voice-Android.apk
python tools/compare_apk.py android/app/build/outputs/apk/release/app-release-unsigned.apk Haas-Voice-Android.apk
```

1. 配布 APK の SHA-256 が同じタグの [release.json](../release.json) と一致するか確認します。
2. 署名の検証が成功し、署名者が 1 件であること、署名証明書の SHA-256 が `2a5a60065374cb5704a41d54b0578f0d452e0b0d494f7297f5931c1877c9d086` と一致することを確認します。
3. [比較スクリプト](tools/compare_apk.py) は、署名に使う所定の 3 エントリを除き、ZIP 内の全ファイル名と展開後の SHA-256 を照合します。差があれば終了コード 1、入力エラーなら 2 です。署名ブロック、ZIP の圧縮方法やタイムスタンプは比較対象外です。署名の検証は手順 2 で行います。

ツールチェーンや環境が異なるとビルド結果に差が出る場合があります。ファイルの一致から確認できるのはビルド内容の対応であり、アプリの安全性や Google の承認を保証するものではありません。v0.3.6 の Google Play プロテクト判定は未確認です。保護機能を有効にしたまま、警告やブロックが出た場合はインストールを中止してください。
