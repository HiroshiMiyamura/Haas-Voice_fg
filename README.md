# Haas Voice for Android

日本語で話すと、カーソルの位置にそのまま文字が入ります。普段の Gboard と組み合わせても、絵文字付きの Haas 音声キーボードに切り替えても使えます。音声認識は端末内で完結します。

**[スマホでインストール](https://yebisu0529-ship-it.github.io/Haas-Voice/)　·　[39秒の実機デモ](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)　·　[ソースとビルド手順](source/README.md)　·　[Apache License 2.0](LICENSE.txt)**

[<img src="images/home.png" width="30%" alt="ホーム">](images/home.png)　[<img src="images/voice-keyboard.png" width="30%" alt="音声キーボード">](images/voice-keyboard.png)　[<img src="images/emoji.png" width="30%" alt="絵文字パレット">](images/emoji.png)

## インストール

Android 8.0 以上の arm64-v8a 端末向けです。Gboard などと併用する直接入力には Android 13 以上が必要です。

Studio Yebisu は有害な動作を目的としたコードを一切組み込んでおりません。アプリと認識エンジンの[ソースコードを全文公開](https://github.com/yebisu0529-ship-it/Haas-Voice/tree/v0.3.5/source)しています。

Google Play 以外での APK 配布です。Google Play プロテクトがスキャンを求めることがあります。保護を有効にしたまま、有害との警告やブロックが出た場合はインストールを中止してください。v0.3.5 の判定は未確認です。

1. [配布ページ](https://yebisu0529-ship-it.github.io/Haas-Voice/#get)または [v0.3.5 のリリース](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/tag/v0.3.5) から署名済みの `Haas-Voice-Android.apk` をダウンロードし、端末で開きます。
2. アプリで日本語モデル（約167 MiB）をダウンロードします。すでに三値版のファイルをお持ちなら「ファイルを選ぶ」から取り込めます。
3. 「音声メモ」の「話す」を押してマイクを許可します。ここで試すだけなら、ユーザー補助や重ねて表示の設定は不要です。

## いつものアプリで入力する

| 使い方 | 操作 |
| --- | --- |
| Gboard から直接入力 | 「フロートマイク」と「直接入力」をオンにします。入力欄を選んでキーボードが開くと、画面の端に波形が現れます。 |
| コピーして貼り付け | 「直接入力」をオフのまま使います。話し終えたら「コピーする」を押し、好きな場所に貼り付けます。 |
| Haas 音声キーボード | 「音声キーボード」から設定して切り替えます。笑顔のキーで絵文字を選び、「音声」でマイクに戻ります。 |

波形をタップし、赤い点が明るくなったら話してください。✓ で確定します。短い一言なら長押しして話し、離すだけで確定できます。長押し中に上へ滑らせて離すと取り消せます。

フロートを動かすときは、指を置いたらすぐにドラッグします。標準の「入力中だけ表示」では、キーボードを閉じると録音が取り消され、波形も消えます。物理キーボードなどを使う場合は「常に表示」も選べます。

[Galaxy で5つの操作を見る（39秒・日本語字幕付き）](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)　·　[タップ](https://yebisu0529-ship-it.github.io/Haas-Voice/media/tap.mp4)　·　[文中に挿入](https://yebisu0529-ship-it.github.io/Haas-Voice/media/hold.mp4)　·　[置換と取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/edit.mp4)　·　[移動と録音の取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/gestures.mp4)

デモは開発時に Galaxy S26 Ultra で撮影しました。スピーカーから流した合成音声を実機のマイクで拾って認識しています。動画は等速で、再生に使った音声を合わせています。

[画像をまとめてダウンロード（ZIP）](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/download/v0.3.5/Haas-Voice-Images.zip)　·　[画像の一覧と使用条件](images/README.md)

## プライバシーと権限

- [権限の一覧](source/android/app/src/main/AndroidManifest.xml)と[ユーザー補助の設定](source/android/app/src/main/res/xml/accessibility_service_config.xml)を公開しています。画面全体の取得は無効です。[直接入力](source/android/app/src/main/java/com/studioyebisu/haasandroid/HaasAccessibilityService.kt)では選択範囲と前後の文字列を照合します。
- [録音](source/android/app/src/main/java/com/studioyebisu/haasandroid/DictationSession.kt)は画面のロック時に中止します。[端末内の認識処理](source/crates/haas-core/src)は Rust で実装しています。録音や文字起こしの履歴をファイルに保存しません。
- 通信は[モデルの取得](source/android/app/src/main/java/com/studioyebisu/haasandroid/ModelImport.kt)と[更新情報の確認](source/android/app/src/main/java/com/studioyebisu/haasandroid/ReleaseClient.kt)、選択した追加辞書の取得に使います。音声、認識結果、入力欄の内容は送信しません。更新のお知らせは設定でオフにできます。アプリが自動で APK をインストールすることはありません。
- 直接入力は Android のユーザー補助を使う任意の機能です。パスワード欄など、相手のアプリから機密扱いと通知された欄では直接入力しません。入力後の文章は送信前に確認してください。

## v0.3.5 の使い方

「入力設定」→「直接入力」で、入力欄への書き込みとコピーを切り替えられます。初回は Android のユーザー補助で「Haas-ja 直接入力」を許可してください。アプリ内でオフにしても Android の許可は残ります。許可自体を取り消すにはユーザー補助でオフにしてください。

この版から、更新があると「今すぐ確認」がダウンロードボタンに変わります。ブラウザで GitHub から APK を取得し、開いて「更新」を選んでください。

ホーム上部の「更新」からアプリ更新を開けます。「入力設定」に「辞書ダウンロード」を追加し、追加辞書の取得数を表示します。

フロートを一時停止するには、Haas Voice の通知を展開して「一時停止」を押します。録音中の音声は破棄されます。停止中の通知をタップすると録音せずに待機に戻ります。「終了」を押した場合はアプリからオンにしてください。通知の操作には通知許可が必要です。ユーザー補助やキーボードの設定は変わりません。

## 辞書を使う

フロートマイクで円を描くと、単語登録の小窓が開きます。「専門辞書」では開発と AI の標準辞書を切り替えたり、[追加辞書](https://github.com/jiiiko000/google-ime-dict)を選んでダウンロードしたりできます。

## v0.3.5 を検証する

[ソースからビルドして配布 APK と照合する手順](source/README.md)を用意しています。署名前のリリースビルドと配布 APK を照合し、署名分を除く全 **914** ファイルの内容が一致することを確認しました。

| v0.3.5（versionCode 35） | 照合値 |
| --- | --- |
| APK サイズ | 6,210,456 バイト |
| APK の SHA-256 | `46940ff0ee8ecbaac8432db39d902dade829e32e98aeb48bb5331c17d668c0d0` |
| 署名証明書の SHA-256 | `2a5a60065374cb5704a41d54b0578f0d452e0b0d494f7297f5931c1877c9d086` |

## ライセンス

Haas Voice の Android アプリ、Rust 推論エンジン、JNI、CLI、公開ビルドツールは **[Apache License 2.0](LICENSE.txt)** のオープンソースです。商用利用、改変、再配布ができます。再配布の際にはライセンスの同梱や変更の明記などの条件を守ってください。

[Third Intelligence の原版 Haas-ja-v1.0](https://huggingface.co/third-intelligence/Haas-ja-v1.0) と [Studio Yebisu の三値版](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary) も Apache License 2.0 です。依存ライブラリ、第三者の商標、動画に映る他社製キーボードや音声には、それぞれの権利者の条件が適用されます。

[適用範囲](licenses/Terms.txt)　·　[モデルの出典と変更](licenses/model.txt)　·　[Android ライブラリ](licenses/android.txt)　·　[Rust ライブラリ](licenses/rust.txt)

© 2026 Studio Yebisu
