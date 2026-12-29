# ビルド環境

- JDK 17、Gradle Wrapper 9.9.4、Android Gradle Plugin 9.2.0、Kotlin 2.4.21。
- ビルドにはリポジトリの `./gradlew` を使用する。このWindows端末では、下記の `.\gradlew-jdk17.bat` を経由して同じWrapperを起動する。CIも同じWrapperを使い、実行バージョンをログに出力する。
- Android StudioのGradle設定は「Wrapper」を選び、更新後にGradle同期を行う。ローカルに別途インストールした旧Gradleを指定しない。

```powershell
.\gradlew-jdk17.bat --version
.\gradlew-jdk17.bat :core:test :desktop:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
```

## このWindows端末のMicrosoft JDK 17設定

2026-11-30に、`C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot` の `release` と実行ファイルのメタデータから、Microsoft OpenJDK `17.0.21.1+2-LTS`（x64）を確認した。確認時にJavaは起動していない。

`gradlew-jdk17.bat` は呼び出し中だけ `JAVA_HOME` をこの場所に設定し、同じJDKの `bin` を `PATH` の先頭に置く。Windows全体の環境変数は変更しない。JDKが存在しなければエラーで止まり、他のJavaには切り替えない。

ローカルの `gradle/gradle-daemon-jvm.properties` は `toolchainVersion=17`・`toolchainVendor=MICROSOFT` に変更し、以前のJava 21取得URLを削除した。このファイルは既存の `.gitignore` により追跡対象外。

専用ランチャーは最初の起動から `org.gradle.java.home` と `org.gradle.java.installations.paths` を上記JDKに固定し、`fromEnv=JAVA_HOME`、`auto-detect=false`、`auto-download=false` を指定する。`--no-daemon` により既存daemonの再利用を避ける（必要な場合は指定JDKで一回限りのdaemonを起動する）。固定引数はユーザー引数の後に渡し、実行対象もこのプロジェクトに固定する。後続の固定引数を無効にしてしまう単独の `--` は、Java起動前にエラーで拒否する。

この設定は専用ランチャー経由で適用する。直接 `gradlew.bat` を呼ぶ場合やIDEからのGradle実行には適用されない。Android Studio本体のJBRは別のため、この変更では更新されない。認証情報を含み得る `gradle.properties`・`local.properties`・署名設定は読み取りも変更もしていない。

設定仕様はGradle公式の[Daemon JVM criteria](https://docs.gradle.org/9.9.4/userguide/gradle_daemon.html#sec:daemon_jvm_criteria)と[Java toolchainの自動検出設定](https://docs.gradle.org/9.9.4/userguide/toolchains.html#sec:auto_detection)を参照。

## Gradle Wrapper

Gradle 9.9.4は、[Issue #83](https://github.com/kisschan/mogura-game/issues/83)で追跡する脆弱性を含め、9.8.2が該当する9件の修正をすべて含む[公式推奨版](https://docs.gradle.org/9.9.4/release-notes.html)（2026-12-22確認）。9.9.1〜9.9.3では一部が残るため使わない。配布ZIPのSHA-256を `gradle/wrapper/gradle-wrapper.properties` に固定し、Wrapper JARも[公式チェックサム](https://gradle.org/release-checksums/)と照合している。

配布ZIPの取得で一時的なHTTP 504などが発生した場合、Wrapperは1秒・2秒・4秒の待機を挟んで最大3回再試行する（初回を含め最大4回）。接続・読み取りのタイムアウトは60秒。取得後は固定SHA-256で検証し、不一致や再試行後も続く取得失敗はエラーとして終了する。

[Kotlinの互換表](https://kotlinlang.org/docs/gradle-configure-project.html)ではKotlin 2.4.21の完全サポート範囲はGradle 9.7.0／AGP 9.3.1まで（2026-12-22確認）。Kotlin 2.3.21のKotlin Gradle pluginには[GHSA-r937-wjx7-w2jp](https://github.com/advisories/GHSA-r937-wjx7-w2jp)があるため、修正済みの2.4系を使う。現在の組み合わせはその範囲外のため、Wrapper更新時は上記の回帰テスト・Android debugビルド・IDE同期を確認する。

更新前から起動しているGradle daemonはWrapperの変更だけでは終了しない。古いJavaの起動を避けるため、今回の切り替えでは旧Javaによる `--stop` は実行しない。専用ランチャーでは `--no-daemon` を使い、既存daemonを再利用せずに起動する。

9.9.4へ更新した端末では、[GHSA-35pj-rg5r-8rpv](https://github.com/gradle/gradle/security/advisories/GHSA-35pj-rg5r-8rpv)に従い、9.9.4で `--stop` を実行してから `<GRADLE_USER_HOME>/daemon/*/registry.bin` を削除する。[GHSA-pcp8-98xm-c6pr](https://github.com/gradle/gradle/security/advisories/GHSA-pcp8-98xm-c6pr)のため、異常終了したdaemonがある状態で9.8.2の `--status`・`--stop` は使わない。9.9.4の `--stop` は9.8.2のdaemonを止めないため、9.8.2のdaemonは3時間の待機終了か端末の再起動で終わらせてから、`registry.bin` を削除する。

## 通信先の証明書（truststore）

Gradleは、通信先を確かめる証明書の一覧として `gradle/certs/gradle-truststore.p12` を使う（`gradle.properties` で指定。公開の証明書だけで、パスワードなしで読める）。中身は次の2つ。片方だけでは、AvastがHTTPSを検査しているかどうかによって `PKIX path building failed` で止まる。CIは毎回、標準の一覧だけで作り直す。

- JDK 17の標準の一覧（`cacerts`）。JDK 17.0.21.1時点のもので、作り直すまで更新されない。
- Avastの検査用の証明書（`avast-web-mail-shield-root.cer`、2026-05-15に登録）。このリポジトリを使う他の環境でも信頼されるため、Avastの検査を使わなくなったら、最後の行を省いて作り直す。

次のどちらかのときに作り直す。どちらでもなければ、同じ中身になるだけでエラーは直らない。

- JDKを更新したとき: 1行目のフォルダー名を新しいJDKに直してから実行する。
- Avastの証明書が替わったとき: 先に `.cer` を新しいものに置き換える。

```powershell
$jdk = 'C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot'
$store = 'gradle\certs\gradle-truststore.p12'
$plain = '-J-Dkeystore.pkcs12.certProtectionAlgorithm=NONE', '-J-Dkeystore.pkcs12.macAlgorithm=NONE'
Remove-Item $store
& "$jdk\bin\keytool.exe" @plain -importkeystore -srckeystore "$jdk\lib\security\cacerts" -srcstorepass changeit -destkeystore $store -deststoretype PKCS12 -deststorepass changeit -noprompt
& "$jdk\bin\keytool.exe" @plain -importcert -alias avast-web-mail-shield-root -file gradle\certs\avast-web-mail-shield-root.cer -keystore $store -storetype PKCS12 -storepass changeit -noprompt
```

途中で失敗したら、`git restore gradle/certs/gradle-truststore.p12` で元に戻す。起動中のGradleは古い一覧を使い続けることがあるため、Android Studioは開き直す。

## 依存物の固定と検証

各モジュールの `gradle.lockfile` で解決した依存バージョンを固定し、`gradle/verification-metadata.xml` のSHA-256で外部依存のPOM・JAR・AAR等を検証する。通常のビルドではロックの不足・変更やハッシュ不一致をエラーにし、CIは `--dependency-verification strict` を明示する。DesktopのJLayerもMaven座標 `javazoom:jlayer:1.0.1` から取得し、検証対象に含める。

意図して依存物を更新するときだけ、次を実行する。

```powershell
.\gradlew-jdk17.bat resolveAndLockAll --write-locks --write-verification-metadata sha256
.\gradlew-jdk17.bat :core:test :desktop:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
```

生成したハッシュは、その時取得したファイルを記録したものにすぎない。差分と公式配布元のチェックサムを確認してから採用する。不明な検証エラーを消す目的でハッシュを再生成しない。OS別のAndroidビルドツールなど、別環境だけで解決される依存物も同様に照合して追加する。

Android Gradle Plugin本体とそのツール（lint・APK署名・bundletool・jetifier・テスト基盤）は、既知の脆弱性がある版のBouncy Castle・Netty・Guava・jose4j・JDOM・Commons Lang・HttpClientを要求する（2026-12-22確認）。`settings.gradle.kts` の `toolLibraryFixes` で、それより古い要求だけを修正版へ上げている。範囲指定や動的な版の要求は変えない。テスト基盤のgRPCは、古い版をNetty 4.1.111以降で使うとデータが壊れる（[grpc-java#11284](https://github.com/grpc/grpc-java/issues/11284)）ため、AGPがエミュレーター制御で使う1.69.1へ揃えている。配布アプリの実行時依存物には含まれない。置き換え前の版のチェックサムは `gradle/verification-metadata.xml` から削除しており、古い版が再び要求されると検証で失敗する。AGPの更新時は `./gradlew buildEnvironment`（AGP本体側。ロックファイルはない）と `androidApp/gradle.lockfile`（lint・テスト基盤）で要求版を確認し、修正版以上になった項目を削除する。

音源作成スクリプト用のローカル `libs/jlayer-1.0.1.jar` は維持し、Javaを起動する前にスクリプト内の固定SHA-256と照合する。更新時はMaven側と同じ公式配布物であることを確認し、この値も併せて更新する。

## 開発コンテナとCI

開発コンテナはNode.js 24.24.0 LTSのイメージdigestで固定し（2026-12-22更新。24.22.2は11月・12月のNode.jsセキュリティリリースの対象）、Claude Code 2.1.319・Codex CLI 0.167.0を指定している。GitHub CLIはDebian版（2.23.0、既知の脆弱性あり）を使わず、公式リリースの2.108.0を固定したSHA-256で照合してから入れる。設定を既存コンテナへ反映するにはコンテナの再ビルドが必要。ホスト側に個別インストールされたCLIのバージョンはこの設定では変わらない。

CIのActionsは公式リリースの完全commit SHAで固定する。更新時はタグ名だけでなく、そのタグの実commitを照合する。Gradleのキャッシュは `basic` を明示し、JDK 17は最新パッチの取得とダウンロード時の署名検証を有効にする。

## モック画像の撮影

`mockups/android/render.mjs` のHTTPサーバーは、撮影に必要なHTML・CSS・画像20ファイルだけを起動時に読み込み、localhostへ配信する。公開ファイルを追加するときは `mockup-server.mjs` の一覧とHTML/CSSの参照を併せて更新する。リポジトリ全体を公開する設定には戻さない。

```powershell
& 'C:\Program Files\nodejs\node.exe' --test mockups/android/mockup-server.test.mjs
```
