# Haas Voice for Android v0.3.1 を検証する

このディレクトリには Android アプリ、Rust 推論エンジン、JNI、PC 用 CLI、単体テスト、ビルドと照合に使うスクリプトを収録しています。バージョンコードは 31、パッケージ名は `com.studioyebisu.haasandroid` です。署名鍵、モデルの重み、デモ用アプリ、検証用録音、開発履歴は含みません。

**自作部分の商業転用禁止。** 閲覧、手元でのビルドと検証、結果の報告ができます。[利用条件](notices/Terms.txt) と [原版・三値版のライセンス](notices/model.txt) を分けて記載しています。

## どこで何を処理するか

| 確認したいこと | 該当する実装 |
| --- | --- |
| 要求する権限とサービス | [AndroidManifest.xml](android/app/src/main/AndroidManifest.xml) · [ユーザー補助の設定](android/app/src/main/res/xml/accessibility_service_config.xml) |
| フロートを押した時の処理とドラッグ判定 | [FloatingVoiceService](android/app/src/main/java/com/studioyebisu/haasandroid/FloatingVoiceService.kt) · [MicPress](android/app/src/main/java/com/studioyebisu/haasandroid/MicPress.kt) |
| マイクの開始・解放、録音中止 | [AudioCapture](android/app/src/main/java/com/studioyebisu/haasandroid/AudioCapture.kt) · [DictationSession](android/app/src/main/java/com/studioyebisu/haasandroid/DictationSession.kt) |
| 選択範囲とカーソル前後の照合、入力と取り消し | [HaasAccessibilityService](android/app/src/main/java/com/studioyebisu/haasandroid/HaasAccessibilityService.kt) · [DirectEditor](android/app/src/main/java/com/studioyebisu/haasandroid/DirectEditor.kt) · [機密欄の判定](android/app/src/main/java/com/studioyebisu/haasandroid/EditorState.kt) |
| 専用の音声キーボードとコピー | [HaasInputMethodService](android/app/src/main/java/com/studioyebisu/haasandroid/HaasInputMethodService.kt) · [VoiceText](android/app/src/main/java/com/studioyebisu/haasandroid/VoiceText.kt) |
| モデルの取得先、SHA-256、取り込みと検証 | [HaasEngine](android/app/src/main/java/com/studioyebisu/haasandroid/HaasEngine.kt) · [ModelImport](android/app/src/main/java/com/studioyebisu/haasandroid/ModelImport.kt) · [ModelPolicy](android/app/src/main/java/com/studioyebisu/haasandroid/ModelPolicy.kt) |
| 更新確認の通信先とタイミング | [ReleasePolicy](android/app/src/main/java/com/studioyebisu/haasandroid/ReleasePolicy.kt) · [ReleaseClient](android/app/src/main/java/com/studioyebisu/haasandroid/ReleaseClient.kt) · [AppUpdates](android/app/src/main/java/com/studioyebisu/haasandroid/AppUpdates.kt) |
| 端末内の音声認識 | [JNI](crates/haas-jni/src/lib.rs) · [Rust エンジン](crates/haas-core/src) · [三値重みの展開](crates/haas-core/src/ternary.rs) |

モデルの取得先は Hugging Face、更新情報の取得先は GitHub Pages の [release.json](https://yebisu0529-ship-it.github.io/Haas-Voice/release.json) です。更新確認は設定でオフにできます。v0.3.1 に APK の自己インストール機能はありません。録音、認識した文章、入力欄の内容をこれらの通信に含める実装はありません。コピー後のクリップボードや入力先のアプリによるデータの扱いは、それぞれの設定を確認してください。

## 未署名の APK をビルドする

対応する [v0.3.1 のソース](https://github.com/yebisu0529-ship-it/Haas-Voice/tree/v0.3.1/source) を使います。Git から取得する場合の例です。

```sh
git clone --branch v0.3.1 --depth 1 https://github.com/yebisu0529-ship-it/Haas-Voice.git
cd Haas-Voice/source
```

検証環境は Windows x64、JDK 17、Gradle 8.11.1、Android SDK Platform 35、Build Tools 35.0.1、NDK 27.3.13750724、Rust 1.100.1、Python 3.13 です。環境変数 `ANDROID_HOME` に Android SDK、`ANDROID_NDK_HOME` に NDK のディレクトリを設定します。Gradle は別途インストールして `PATH` に追加してください。初回は依存関係のダウンロードに通信が必要です。ビルドに音声データや認識モデルは必要ありません。

```sh
rustup target add aarch64-linux-android
cargo test --locked --release --workspace
python tools/build_android_native.py
gradle -p android --no-daemon --max-workers=4 :app:assembleRelease :app:testReleaseUnitTest :app:lintRelease
python tools/verify_android.py release
python tools/test_compare_apk.py
```

`build_android_native.py` で作った arm64-v8a 用のライブラリを Gradle が取り込みます。生成物は `android/app/build/outputs/apk/release/app-release-unsigned.apk` です。検証スクリプトは権限一覧、ユーザー補助の設定、バックアップの除外、DEX、ネイティブライブラリ、同梱の利用条件を確認します。

## 配布 APK と比較する

以下はインストールせずに行えます。[リリース](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/tag/v0.3.1) から取得した `Haas-Voice-Android.apk` をこのディレクトリに置き、Android SDK の Build Tools を `PATH` に追加します。

```sh
python -c "import hashlib, pathlib; print(hashlib.sha256(pathlib.Path('Haas-Voice-Android.apk').read_bytes()).hexdigest())"
apksigner verify --verbose --print-certs Haas-Voice-Android.apk
python tools/compare_apk.py android/app/build/outputs/apk/release/app-release-unsigned.apk Haas-Voice-Android.apk
```

1. 配布 APK の SHA-256 が同じタグの [release.json](../release.json) と一致するか確認します。
2. 署名の検証が成功し、署名者が 1 件であること、署名証明書の SHA-256 が `2a5a60065374cb5704a41d54b0578f0d452e0b0d494f7297f5931c1877c9d086` と一致することを確認します。
3. [比較スクリプト](tools/compare_apk.py) は、署名に使う所定の 3 エントリを除き、ZIP 内の全ファイル名と展開後の SHA-256 を照合します。差があれば終了コード 1、入力エラーなら 2 です。署名ブロック、ZIP の圧縮方法やタイムスタンプは比較対象外です。署名の検証は手順 2 で行います。

ツールチェーンや環境が異なるとビルド結果に差が出る場合があります。ファイルの一致から確認できるのはビルド内容の対応です。アプリの安全性や Google の承認を保証するものではありません。v0.3.0 は Google Play プロテクトでブロックされ、配布を停止しています。v0.3.1 の判定は未確認です。保護機能を有効にしたまま、警告やブロックが出た場合はインストールを中止してください。
