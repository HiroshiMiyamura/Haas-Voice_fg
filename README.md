# Haas Voice for Android

いつものキーボードを開いたまま、波形をタップして話すと、カーソルの位置に日本語が入ります。音声認識は端末内で動きます。

> [!WARNING]
> 旧版 v0.3.0 は Galaxy S26 Ultra で Google Play プロテクトによりインストールをブロックされました。旧版は配布停止中です。Google に旧版の再審査を申請し、結果は未確認です。
>
> **v0.3.1 の Play プロテクト判定は未確認です。** 保護機能は有効にしたまま、警告やブロックが表示された場合はインストールを中止してください。ソースの公開や署名は安全性を保証するものではありません。

**[スマホ向けの配布ページ](https://yebisu0529-ship-it.github.io/Haas-Voice/)　·　[ソースを読む](source)　·　[署名済み APK とリリース情報](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/tag/v0.3.1)**

Android 8.0 以上の arm64-v8a 端末向けです。Gboard などと併用する直接入力には Android 13 以上が必要です。初回に日本語モデル（約167 MiB）をダウンロードするか、ファイルを選んで取り込みます。Google Play 以外で配布する個人開発のアプリです。

## 使い方

1. 「音声メモ」の「話す」で試せます。音声メモではマイクだけを使います。
2. ほかのアプリでも使う場合は「フロートマイク」をオンにします。直接入力には任意のユーザー補助の設定が必要です。手動コピーと専用の音声キーボードも選べます。
3. 波形をタップし、赤い点が明るくなったら話します。✓ で確定します。長押しの場合は離すと確定します。移動するときは長押しになる前にドラッグします。

[Galaxy で5つの操作を見る（39秒・日本語字幕付き）](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)　·　[タップ](https://yebisu0529-ship-it.github.io/Haas-Voice/media/tap.mp4)　·　[文中に挿入](https://yebisu0529-ship-it.github.io/Haas-Voice/media/hold.mp4)　·　[置換と取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/edit.mp4)　·　[移動と録音の取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/gestures.mp4)

動画は旧版のデモ用メモ画面と Gboard を等速で収録したものです。スピーカーで流した合成音声を実機のマイクで認識し、再生に使った音声を動画に合わせています。

## v0.3.1 を自分で確認する

- [権限の一覧](source/android/app/src/main/AndroidManifest.xml)と[ユーザー補助の設定](source/android/app/src/main/res/xml/accessibility_service_config.xml)を公開しています。画面全体の取得は無効です。[直接入力](source/android/app/src/main/java/com/studioyebisu/haasandroid/HaasAccessibilityService.kt)では選択範囲と前後の文字列を照合します。
- [録音](source/android/app/src/main/java/com/studioyebisu/haasandroid/DictationSession.kt)は画面のロック時に中止します。[端末内の認識処理](source/crates/haas-core/src)は Rust で実装しています。録音や文字起こしの履歴をファイルに保存しません。
- 通信は[モデルの取得](source/android/app/src/main/java/com/studioyebisu/haasandroid/ModelImport.kt)と[更新情報の確認](source/android/app/src/main/java/com/studioyebisu/haasandroid/ReleaseClient.kt)に使います。アプリが APK を取得・インストールする仕組みを削除しました。更新のお知らせは初期状態でオンです。アプリ内でオフにできます。

[ソースからビルドして配布 APK と照合する手順](source/README.md)があります。開発時の同一環境で公開用ファイルだけから再ビルドし、署名分を除いた全907ファイルの内容が配布 APK と一致したことを確認しました。

| v0.3.1（versionCode 31） | 照合値 |
| --- | --- |
| APK サイズ | 6,164,967 バイト |
| APK の SHA-256 | `0c4ede1dc23f3482ce690ad51b420214a07bd81a139edb9750166ee3b4e643f3` |
| 署名証明書の SHA-256 | `2a5a60065374cb5704a41d54b0578f0d452e0b0d494f7297f5931c1877c9d086` |

[更新情報](release.json)　·　[旧版の経緯と対応](https://yebisu0529-ship-it.github.io/Haas-Voice/#how)　·　[Google Play プロテクトについて](https://support.google.com/googleplay/answer/2812853?hl=ja)

## 利用条件

**自作部分の商業転用禁止。** 手元での閲覧・ビルド・動作検証と、公式 APK を使った個人の音声入力ができます。仕事のメモや原稿の作成にも使えます。自作コードや APK の販売、製品・サービスへの組み込み、広告収益化、改変版を含む再配布には事前の書面による許可が必要です。自作部分に OSS ライセンスは付与していません。

[Third Intelligence の原版 Haas-ja-v1.0](https://huggingface.co/third-intelligence/Haas-ja-v1.0/blob/660728d39019e5e065046154beca44ac9a66a540/README.md#license) の重み・推論コード、[三値版](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary#license-and-attribution) の重み・同梱の Python コードは Apache License 2.0 です。これらと第三者のライブラリには各ライセンスが適用され、アプリ独自の商業転用禁止は適用されません。

[利用条件の全文](LICENSE.txt)　·　[モデルの出典と変更](licenses/model.txt)　·　[Android ライブラリ](licenses/android.txt)　·　[Rust ライブラリ](licenses/rust.txt)　·　[Apache License 2.0](licenses/Apache-2.0.txt)

© 2026 Studio Yebisu
