# 第0段階のビルドと配布

Android SDK Platform 36 と Build Tools 35.0.0、JDK 17 または 21 を用意し、`ANDROID_HOME` または Android Studio の SDK 設定で SDK を指定する。GitHub Actions は JDK 17 を使う。

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug
```

- 端末で確認する APK は `app/build/outputs/apk/debug/app-debug.apk`。
- GitHub Actions は push と pull request でビルドと lint を実行し、デバッグ APK を実行結果に添付する。タグの push では未署名の `karaoke-recorder-unsigned.apk` を同じタグの GitHub Release に添付する。新規 Release はプレリリースとして作成する。
- 配布用署名を有効にする段階で、同一の配布用鍵を継続して使う。GitHub Actions の Secrets 名は `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD` を仮置きとする。署名ジョブに接続する際はキーストアをランナーの一時領域に復元し、署名済み APK の検証後に添付する。実値をリポジトリ、成果物、ログに残さない。
- ジャケットは同梱のサンプル画像。追加テイク、評価、選んだ環境はメモリに保持する。Room は将来の索引用として想定している。

## m4a メタデータの候補

| 候補 | カスタムタグとチャプター | 検証時の論点 |
| --- | --- | --- |
| MP4v2（C/C++） | iTunes 形式の freeform タグに UTF-8 の JSON を格納できる。QuickTime 形式・Nero 形式のチャプターを操作する API がある。[iTMF API](https://mp4v2.org/api/group__mp4__itmf__generic.html) · [チャプター API](https://mp4v2.org/api/group__mp4__chapter.html) | Android NDK でのビルド、JNI、ライセンス条件を確認する。 |
| FFmpeg / libavformat | MOV/MP4 muxer の `use_metadata_tags` で任意のキーを `mdta` に書ける。FFmetadata 経由でチャプターを渡せる。[公式フォーマット文書](https://www.ffmpeg.org/ffmpeg-formats.html) | 音声をコピーした試作の比較基準にする。標準タグやカバーアートを読むプレイヤーとの互換性は、`mdta` 使用時にも検証する。 |

次段階では日本語コメントとバージョン付き JSON、時刻付きのマーカーを持つ m4a を試作する。`ffprobe -v error -show_format -show_chapters -of json <試作ファイル>` で読み取り、更新前後で AAC パケットのハッシュと時刻を比較する。Android のプレイヤーで標準タグを、実際にファイルを渡す AI でコメントと JSON の読み取りを確認する。[ffprobe のオプション](https://www.ffmpeg.org/ffprobe.html)

## 試作の既定値

- 難易度のピッチは音程の跳躍・取りにくさ、テンションは曲の勢い・声の張り・盛り上がりの強さ。完成度は手動評価。
- 将来の再生キューは曲画面ではその曲の表示中のテイク、ベスト一覧では各曲のベストテイクを使う想定。

## ダミージャケット

ImageGen で生成した4点を `app/src/main/assets/artwork/` に同梱した。

<details>
<summary>画像生成に使ったプロンプト</summary>

> Create a single text-free 2×2 contact sheet of four different original square album-jacket photos for a karaoke diary demo. Exact equal quadrants, edge-to-edge without borders, each independently composed to form a finished cover when separated. Top left: Japanese rural railway crossing on a quiet midsummer day under powder blue sky with cumulus and dark green tree silhouettes. Top right: deep dusty plum shadows on a concrete stairwell, warm wedge of early morning light. Bottom left: indigo coasts and luminous teal waves seen from a bluff, mist and blue hour. Bottom right: golden sunlight through a late-autumn Japanese woodland. Analog Japanese indie editorial photography, subtle film grain, restrained color, strong readable compositions at thumbnail size. No people, no lettering, no logos, no existing album artwork.

</details>
