# Haas Voice for Android

日本語で話すと、カーソルの位置にそのまま文字が入ります。普段の Gboard と組み合わせても、絵文字付きの Haas 音声キーボードに切り替えても使えます。音声認識は端末内で完結します。

**[スマホでインストール](https://yebisu0529-ship-it.github.io/Haas-Voice/)　·　[39秒の実機デモ](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)　·　[ソースとビルド手順](source/README.md)　·　[Apache License 2.0](LICENSE.txt)**

[<img src="images/home.png" width="30%" alt="ホーム">](images/home.png)　[<img src="images/voice-keyboard.png" width="30%" alt="音声キーボード">](images/voice-keyboard.png)　[<img src="images/emoji.png" width="30%" alt="絵文字パレット">](images/emoji.png)

## インストール

Android 8.0 以上の arm64-v8a 端末向けです。Gboard などと併用する直接入力には Android 13 以上が必要です。

Studio Yebisu は有害な動作を目的としたコードを一切組み込んでおりません。アプリと認識エンジンの[ソースコードを全文公開](https://github.com/yebisu0529-ship-it/Haas-Voice/tree/v0.3.6/source)しています。

Google Play 以外での APK 配布です。Google Play プロテクトがスキャンを求めることがあります。保護を有効にしたまま、有害との警告やブロックが出た場合はインストールを中止してください。v0.3.6 の判定は未確認です。

1. [配布ページ](https://yebisu0529-ship-it.github.io/Haas-Voice/#get)または [v0.3.6 のリリース](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/tag/v0.3.6) から署名済みの `Haas-Voice-Android.apk` をダウンロードし、端末で開きます。
2. アプリで日本語モデルを選んでダウンロードします。容量を抑えた三値版 v1.5（約168 MiB）と、原版に近い認識精度の4ビット版 v1.5（約323 MiB）があります。モデルのファイルをお持ちなら「ファイルを選ぶ」から取り込めます。
3. 「音声メモ」の「話す」を押してマイクを許可します。ここで試すだけなら、ユーザー補助や重ねて表示の設定は不要です。

## いつものアプリで入力する

| 使い方 | 操作 |
| --- | --- |
| Gboard から直接入力 | 「フロートマイク」と「直接入力」をオンにします。入力欄を選んでキーボードが開くと、画面の端に波形が現れます。 |
| コピーして貼り付け | 「直接入力」をオフのまま使います。話し終えたら「コピーする」を押し、好きな場所に貼り付けます。 |
| Haas 音声キーボード | 「音声キーボード」から設定して切り替えます。ユーザー補助は不要です。笑顔のキーで絵文字を選び、「音声」でマイクに戻ります。左端の切替キー1タップで Gboard など直前のキーボードに戻れます。 |

波形をタップし、赤い点が明るくなったら話してください。✓ で確定します。短い一言なら長押しして話し、離すだけで確定できます。長押し中に上へ滑らせて離すと取り消せます。

フロートを動かすときは、指を置いたらすぐにドラッグします。標準の「入力中だけ表示」では、キーボードを閉じると録音が取り消され、波形も消えます。物理キーボードなどを使う場合は「常に表示」も選べます。

[Galaxy で5つの操作を見る（39秒・日本語字幕付き）](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)　·　[タップ](https://yebisu0529-ship-it.github.io/Haas-Voice/media/tap.mp4)　·　[文中に挿入](https://yebisu0529-ship-it.github.io/Haas-Voice/media/hold.mp4)　·　[置換と取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/edit.mp4)　·　[移動と録音の取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/gestures.mp4)

デモは開発時に Galaxy S26 Ultra で撮影しました。スピーカーから流した合成音声を実機のマイクで拾って認識しています。動画は等速で、再生に使った音声を合わせています。

[画像をまとめてダウンロード（ZIP）](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/download/v0.3.6/Haas-Voice-Images.zip)　·　[画像の一覧と使用条件](images/README.md)

## プライバシーと権限

- [権限の一覧](source/android/app/src/main/AndroidManifest.xml)と[ユーザー補助の設定](source/android/app/src/main/res/xml/accessibility_service_config.xml)を公開しています。画面全体の取得は無効です。[直接入力](source/android/app/src/main/java/com/studioyebisu/haasandroid/HaasAccessibilityService.kt)では選択範囲と前後の文字列を照合します。
- [録音](source/android/app/src/main/java/com/studioyebisu/haasandroid/DictationSession.kt)は画面のロック時に中止します。[端末内の認識処理](source/crates/haas-core/src)は Rust で実装しています。録音や文字起こしの履歴をファイルに保存しません。
- 通信は[モデルの取得](source/android/app/src/main/java/com/studioyebisu/haasandroid/ModelImport.kt)と[更新情報の確認](source/android/app/src/main/java/com/studioyebisu/haasandroid/ReleaseClient.kt)、選択した追加辞書の取得に使います。モデルは版を固定した Hugging Face の[取得先](source/android/app/src/main/java/com/studioyebisu/haasandroid/ModelVariant.kt)から取得し、サイズと SHA-256 を照合します。音声、認識結果、入力欄の内容は送信しません。更新のお知らせは設定でオフにできます。アプリが自動で APK をインストールすることはありません。
- 直接入力は Android のユーザー補助を使う任意の機能です。パスワード欄など、相手のアプリから機密扱いと通知された欄では直接入力しません。入力後の文章は送信前に確認してください。

## v0.3.6 の使い方

初回は日本語の認識モデルを2つの版から選びます。容量を抑えるなら三値版 v1.5（168.05 MiB、文字誤り率 4.97%）、原版に近い認識精度を重視するなら4ビット版 v1.5（322.85 MiB、同 4.06%）です。文字誤り率は Google FLEURS 日本語 test 650件の verbatim 評価です。あとから「入力設定」の「認識モデル」で別の版を取得したり切り替えたりできます。切り替えに失敗した場合は直前のモデルを使い続けます。

取得済みの版は削除しません。以前の版から更新した場合は、取得済みの三値版 v1.0 をそのまま使い続けます。v1.0 はアプリから新たにダウンロードできませんが、端末上のファイルからは取り込めます。書き起こしは発話に忠実な `verbatim` モードだけです。言い直しを整える `intended` モード、話者フォーカス、バッファ付きストリーミングは、Hugging Face のモデルに同梱の Python 実装だけが対応します。

ホームの「直接入力」を初めてオンにすると、利用内容の確認後に Android のユーザー補助設定が開きます。「Haas-ja 直接入力」をオンにしてください。ホームでスイッチをオフにするとアプリ内ではコピーのみに切り替わりますが、Android のユーザー補助の許可自体は残ります。

PayPay などの決済・金融アプリでは、配布元にかかわらず OS のユーザー補助が有効なままだと利用を制限される場合があります。その場合は「直接入力」下の案内から「Haasのユーザー補助を無効化」を選ぶか、Android のユーザー補助設定で「Haas-ja 直接入力」をオフにしてください。他のユーザー補助アプリは変更しません。前面アプリの監視や自動切り替えは行いません。

ユーザー補助をオフにしたまま入力欄に書き込みたい場合は、ホームの「音声キーボード」から「Haas-ja 音声入力」を有効にします。ユーザー補助なしで音声・句読点・絵文字を入力でき、左端の切替キー1タップで Gboard など直前のキーボードに戻れます。

ホーム上部の「更新」を開き、更新がある場合はバージョン番号付きのダウンロードボタンをタップします。ブラウザで GitHub から APK を取得し、開いて「更新」を選んでください。「入力設定」の「辞書ダウンロード」から専門辞書を管理できます。

フロートを一時停止するには、Haas Voice の通知を展開して「一時停止」を押します。録音中の音声は破棄されます。停止中の通知をタップすると録音せずに待機に戻ります。「終了」を押した場合はアプリからオンにしてください。通知の操作には通知許可が必要です。ユーザー補助やキーボードの設定は変わりません。

## 辞書を使う

フロートマイクで円を描くと、単語登録の小窓が開きます。「専門辞書」では開発と AI の標準辞書を切り替えたり、[追加辞書](https://github.com/jiiiko000/google-ime-dict)を選んでダウンロードしたりできます。

## v0.3.6 を検証する

[ソースからビルドして配布 APK と照合する手順](source/README.md)を用意しています。署名前のリリースビルドと配布 APK を照合し、署名分を除く全 **914** ファイルの内容が一致することを確認しました。

| v0.3.6（versionCode 36） | 照合値 |
| --- | --- |
| APK サイズ | 6,235,032 バイト |
| APK の SHA-256 | `d580c0b55f636c2e75c2837c93e2ff404525cd72684262b3dd0f8c2a3c2b0dea` |
| 署名証明書の SHA-256 | `2a5a60065374cb5704a41d54b0578f0d452e0b0d494f7297f5931c1877c9d086` |

## ライセンス

Haas Voice の Android アプリ、Rust 推論エンジン、JNI、CLI、公開ビルドツールは **[Apache License 2.0](LICENSE.txt)** のオープンソースです。商用利用、改変、再配布ができます。再配布の際にはライセンスの同梱や変更の明記などの条件を守ってください。

[Third Intelligence の原版 Haas-ja-v1.5](https://huggingface.co/third-intelligence/Haas-ja-v1.5) と [Studio Yebisu の三値版・4ビット版](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit)、以前の [Haas-ja-v1.0](https://huggingface.co/third-intelligence/Haas-ja-v1.0) と[三値版](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary)も Apache License 2.0 です。依存ライブラリ、第三者の商標、動画に映る他社製キーボードや音声には、それぞれの権利者の条件が適用されます。

[適用範囲](licenses/Terms.txt)　·　[モデルの出典と変更](licenses/model.txt)　·　[Android ライブラリ](licenses/android.txt)　·　[Rust ライブラリ](licenses/rust.txt)

© 2026 Studio Yebisu
