# Haas Voice for Android

Gboard を開いたまま、話した日本語をカーソルの位置に入力できます。初回にモデルを用意した後は、端末内で音声を認識します。

**[スマホ向け配布ページ](https://yebisu0529-ship-it.github.io/Haas-Voice/)**　·　[署名済み APK をダウンロード](https://github.com/yebisu0529-ship-it/Haas-Voice/releases/latest/download/Haas-Voice-Android.apk)　·　[更新履歴](https://github.com/yebisu0529-ship-it/Haas-Voice/releases)

Android 8.0 以上、arm64-v8a 対応。実機での検証は Galaxy S26 Ultra（Android 17）で行いました。Google Play 外での配布です。

## はじめに

1. 上のリンクから APK を入れ、Haas Voice を開きます。
2. 日本語認識モデル（約167 MiB）をダウンロードします。手元の同じファイルも使えます。
3. Gboard と一緒に使う場合は「フロートマイク」と「直接入力」をオンにします。「直接入力」はユーザー補助で入力欄と選択範囲を読み、認識した言葉を書き込みます。アプリ内のメモだけで試すこともできます。
4. 入力欄を開き、波形をタップします。赤い点が明るくなったら話し、チェックで確定します。短い言葉なら長押しして離すだけで入力できます。

更新のお知らせは初期設定でオン、自動更新はオフです。アプリ右上の設定から「アプリ更新」を開くと、今すぐ更新を確認できます。[配布中の版と SHA-256](release.json)

## 実機デモ

[5つの操作を見る（39秒・日本語字幕付き）](https://yebisu0529-ship-it.github.io/Haas-Voice/#demo)

[タップして音声入力](https://yebisu0529-ship-it.github.io/Haas-Voice/media/tap.mp4)　·　[文の途中に挿入](https://yebisu0529-ship-it.github.io/Haas-Voice/media/hold.mp4)　·　[選択部分の置換と元に戻す操作](https://yebisu0529-ship-it.github.io/Haas-Voice/media/edit.mp4)　·　[移動と録音の取り消し](https://yebisu0529-ship-it.github.io/Haas-Voice/media/gestures.mp4)

デモ用メモと Gboard を等速で収録しました。端末のスピーカーから流した合成音声をマイクで認識し、再生した音声を動画に合わせています。

## 配布とライセンス

ここは Studio Yebisu の配布専用リポジトリです。アプリと認識エンジンのソースコードは非公開です。GitHub の「Source code」には配布サイトのファイルが入っています。スマートフォンには `Haas-Voice-Android.apk` をお使いください。

[モデルと変更内容](licenses/model.txt)　·　[Android ライブラリ](licenses/android.txt)　·　[Rust ライブラリ](licenses/rust.txt)　·　[Apache License 2.0](licenses/Apache-2.0.txt)

© 2026 Studio Yebisu
