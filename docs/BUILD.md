# karaoke-recorder のビルドと配布

Android SDK Platform 36、Build Tools 35.0.0、JDK 17 を用意し、`ANDROID_HOME` または Android Studio の設定で SDK を指定する。

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug
```

デバッグ APK は `app/build/outputs/apk/debug/app-debug.apk`。GitHub Actions が `v*` タグをビルドし、登録済みの配布鍵で署名した `karaoke-recorder.apk` を GitHub Release に添付する。Obtainium の更新では同じアプリ ID と署名を使う。

## 保存と復元

- 録音はアプリ固有の外部ストレージの `KaraokeRecorder/<アーティスト>/<曲>/` に保存する。ファイル名は内部IDを使う。曲の編集後は次回から新しい名前のフォルダに保存し、以前のテイクへの参照を保つ。
- m4a に標準タグ、日本語コメント、`com.karaokerecorder.app:karaoke_recording` の MP4 freeform タグを入れる。JSON エンベロープは `karaoke-recorder/recording` と `schema_version` を含む。曲・録音・セッションのIDはパスから独立する。項目は任意・追加可能とし、既存の意味を変える場合は新しい項目を使う。
- タグの更新は同じフォルダの一時コピーを作ってから原子的に置き換える。既知の項目を更新し、未知の JSON 項目を引き継ぐ。既存バージョンより新しいエンベロープについても、バージョン番号を維持する。
- 「設定 → 録音フォルダから索引を復元」で未登録の録音を追加できる。メタデータから曲・テイク・環境を復元し、構造化タグがないファイルでは標準タグ、フォルダ、音声のチャンネル数とファイル日時を使う。録音前の曲やセッションと曲の評価履歴は、同じ保存ルート内のバージョン付きカタログに保存する。
- Room のスキーマは `app/schemas/` に履歴を残す。今後の変更では既存スキーマからのマイグレーションを定義する。

標準タグ・日本語コメント・JSON と AAC の形式は次のコマンドで確認できる。

```sh
ffprobe -v error -show_format -show_streams -of json <録音ファイル.m4a>
```

Android 実機では録音時にマイクを許可し、練習／レコを各1件保存する。リテイクと中止の後に番号が連続すること、曲画面から再生・一時停止・シークができること、画面オフでも通知から再生を操作できることを確認する。
