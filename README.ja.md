<div align="center">

<img src="./docs/images/logo.png" alt="QuayBot Logo" width="160" />

<h1>QuayBot</h1>

<p><strong>DeepSeek Harness（DSH）を、いつでもどこでも手元に。</strong><br/>
リモート AI エージェントを自在に操るセキュリティファーストの Android ネイティブクライアント——ポート非公開の SSH トンネル、Remote Gateway 多重化、マルチ BOT ワークスペース、仮想スクリーン操作、ホスト監視を一つに凝縮。</p>

<p>
  <a href="https://github.com/kdczyz/Quaybot/releases"><img src="https://img.shields.io/badge/version-0.1.1-2563EB?style=flat-square" alt="Version" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/Kotlin-2.0.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/SDK-26%20~%2034-F97316?style=flat-square" alt="Android SDK" />
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-MIT-10B981?style=flat-square" alt="License" /></a>
</p>

<p>
  <a href="./README.md">简体中文</a> ·
  <a href="./README.en.md">English</a> ·
  <strong>日本語</strong>
</p>

<p>
  <a href="#選ばれる理由">選ばれる理由</a> •
  <a href="#主な機能">主な機能</a> •
  <a href="#接続方式の比較">接続方式</a> •
  <a href="#アーキテクチャ">アーキテクチャ</a> •
  <a href="#クイックスタート">クイックスタート</a> •
  <a href="#セキュリティモデル">セキュリティ</a> •
  <a href="#ドキュメント">ドキュメント</a>
</p>

</div>

---

> [!NOTE]
> 本プロジェクトは、ご自身が所有する、または明示的な運用許可を得た DeepSeek Harness（DSH）ホストへの接続のみを目的としています。

## 選ばれる理由

ワークステーションやサーバー上で自律型コーディング・リサーチエージェントを動かすのは強力ですが、席を離れた途端に課題が生まれます。モバイルブラウザはバックグラウンドで WebSocket が切断されやすく、複雑なツール実行履歴やコード Diff の確認も困難で、進捗を見るためだけにポートを外部公開するのはセキュリティ上のリスクを伴います。

**QuayBot** は、デスクトップ同等の DSH コントロールプレーンをネイティブ Android アプリとして手元に届けます。

- **デスクを離れても主導権をキープ** —— ツール実行の承認、コード Diff のレビュー、実行中エージェントへの割り込み／キュー指示、長時間タスクの完了や入力待ちのプッシュ通知をスマホから完結。
- **パブリックポートの開放は不要** —— SSH マネージドトンネルでリモートの `dsh web` を自動起動し、`127.0.0.1` 経由のみで安全に通信。TLS 保護された Remote Gateway への直接接続も選択可能。
- **信頼性とプライバシーを最優先** —— Android Keystore による暗号化保存、SSH ホスト鍵の TOFU ピンニング、フォアグラウンド接続維持、100% オフラインの Markdown / Mermaid / KaTeX 描画を標準搭載。

---

## 主な機能

### エージェントチャット＆セッション制御
- **デスクトップ同等のワークスペース**：フォルダ分類、ピン留め、アーカイブ、検索に対応。暗号化ローカルキャッシュにより `0ms` での瞬時なセッション切り替えを実現します。
- **リッチなストリーミング体験**：リアルタイムの応答ストリーム、推論強度（Thinking Effort）調整付き思考ブロック、ツール呼び出しトレース、コード変更 Diff・成果物カード、`/` スラッシュコマンド、Skill オーバーレイに対応。
- **実行中のリアルタイム介入**：エージェント稼働中でも**割り込み（Interject）／キュー追加（Queue）**の 2 系統で指示を送れるほか、ワンタップ停止やリモートホストのディレクトリ閲覧も行えます。

### BOT モード・仮想スクリーン・成果物管理
- **マルチ BOT ワークスペース**：同一オリジンの `/botmode/api/...` 経由で `dsh-quay-bot` プラグインと連携し、BOT チーム編成、グループルーム、カスタムロール指示、BOT ごとのモデル割り当てを一元管理。プラグイン未導入の BOT ページからは最新版をワンタップでインストールできます。
- **操作可能なリモート仮想スクリーン**：専用サイドバーからリモートデスクトップ画面をリアルタイム表示・操作でき、横画面表示・タッチジェスチャー・キーボード入力に対応します。
- **ゲートウェイ成果物パネル**：テキスト・Markdown・コード・画像のインラインプレビュー、単体ファイルのストリーミングダウンロード、`manifest.json` 付きの複数ファイル ZIP 一括ダウンロード、さらにスマホから BOT へのファイルアップロードに対応。
- **ダウンロード進捗とワンタップオープン**：UI と通知シェードにリアルタイム進捗を表示し、完了通知の「開く」から保存済みファイルを直接起動。保存先ディレクトリは設定画面で SAF により選択可能（ストレージ権限不要）。

### ホスト監視＆バックグラウンド常駐
- **ライブシステムメトリクス**：右サイドバーでリモートホストの CPU・メモリ・ディスク使用率、稼働時間、トークン消費量、実行トレースのタイムラインを一覧できます。
- **途切れないバックグラウンド通知**：軽量フォアグラウンドサービス（`DshKeepAliveService`）が画面オフ時の WebSocket 切断を防ぎ、**タスク完了・承認待ち・質問・エラー中断**をタイムリーに通知します。

### ネイティブ描画の生き生きとした Bot アバター
- **100% Compose ネイティブ描画**：WebView の負荷や空白フレーム問題を一掃し、純粋な `Canvas` 上に Grok エンジンを移植——48 点閉鎖アイリング、3 重バッファ減衰スプリング、15 種類の表情、12 種類のクレイカラーパレット、軌道パーティクルを備えています。
- **トレース連動のステータス変化**：エージェントの挙動に応じて `idle` / `thinking` / `working` / `waiting` / `blocked` / `done` の各状態をシームレスに表現。
- **自由度の高いカスタマイズ**：19 種類のギャラリーアバターを内蔵し、ドラッグによる 3D 回転プレビュー、HSV カラーピッカー、クレイ質感トグル、カスタム JSON インポートに対応します。

### 設定管理＆完全オフライン描画
- **動的 DSH コントロールパネル**：DSH Schemastery スキーマをネイティブ描画し、モデル検出、プロバイダ認証情報、プラグインマーケット、アカウントログイン、エージェントプリセットを網羅。
- **100% オフラインのリッチテキスト**：Markdown、Mermaid ダイアグラム、KaTeX 数式を外部通信ゼロでレンダリングします。

---

## 接続方式の比較

ネットワーク構成に合わせて最適な接続方式を選べます：

| モード | おすすめの環境 | 公開ポート要否 | 通信・認証方式 | 診断機能 |
|---|---|---|---|---|
| **SSH マネージドトンネル** | 自宅サーバー、NAT 配下のワークステーション、ゼロトラスト環境 | **不要**（SSH のみ） | JSch SSH + ローカルループバック転送（`127.0.0.1:<localPort>`）。`dsh web` を自動検出・冪等起動／再利用 | SSH 5 段階テスト |
| **Remote Gateway** | リバースプロキシや社内 TLS 環境（Caddy など） | 任意（LAN または TLS プロキシ） | HTTP + WebSocket（`/api/remote.mux`）直接接続 + Host Fence。起動トークンは Cookie 交換のみに使用し非永続化 | Gateway 3 段階テスト |

いずれの方式も指数バックオフによる自動再接続と、複数ホスト間のスムーズな切り替えに対応しています。

---

## アーキテクチャ

```mermaid
flowchart LR
    subgraph Android["QuayBot (Android / Jetpack Compose)"]
        UI["Compose UI\nチャット · BOT チーム · 仮想スクリーン · 設定"]
        VM["GatewayViewModel & LiveSession\nイベント Reducer · SessionCache"]
        NET["トランスポート層\nDshMux (WS) · DshRpc (HTTP) · BotModeClient"]
        SEC["セキュアストレージ\nAndroid Keystore (AES256-GCM) · TOFU known_hosts"]
        UI <--> VM
        VM <--> NET
        VM <--> SEC
    end

    subgraph Transport["接続経路"]
        SSH["SSH マネージドトンネル\nJSch + LocalForwarder -> 127.0.0.1"]
        GW["Remote Gateway\nTLS / リバースプロキシ + Host Fence"]
    end

    subgraph Host["リモート DSH ホスト"]
        DSH["dsh web\n/api/remote.mux · /api/*"]
        BOT["dsh-quay-bot プラグイン\n/botmode/api/* · ホスト監視 · 成果物"]
        DSH <--> BOT
    end

    NET --> SSH --> DSH
    NET --> GW --> DSH
```

<details>
<summary><strong>ソース構成と通信プロトコル</strong></summary>

```text
app/src/main/java/com/dsh/remote/
├── net/        DshMux（/api/remote.mux 多重化）、DshRpc（Typert RPC）、
│               GatewayHttpClient（token -> cookie）、MemoryCookieJar、LanBridgeClient（オプション）
├── ssh/        SshSession（JSch）、SshTunnelConnector、LocalForwarder、RemoteDshBootstrap、
│               KnownHostsStore（TOFU ホスト鍵ピンニング）
├── gateway/    LiveSession（接続・セッション・プロジェクション制御）、ChatTranscript（イベント reducer）、
│               BotModeClient、DshCards、DshSettingsSnapshot、DshDeliverables、SessionCache
├── notify/     DshKeepAliveService（フォアグラウンド接続維持）、DshNotificationManager
├── ui/         GatewayViewModel、Compose 画面群（チャット / サイドバー / Bot アバター / 仮想スクリーン / 設定）
└── store/      SecureGatewayStore（EncryptedFile + Android Keystore）
```

**通信プロトコル**：WebSocket 多重化フレームには `open` / `item` / `end` / `cancel` を用い、各接続世代は `$events` の `ready` フレームで確定します。会話ストリームは `session/follow`（`snapshot` / `event` / `assistant-stream`）、カードは `session/projections`、制御 RPC は `POST /api/<endpoint>` の Typert エンベロープで通信します。

</details>

---

## クイックスタート

### 動作要件

- **JDK 17 以上**（CI 環境は JDK 21）
- **Android SDK 34**（`minSdk 26` / Android 8.0 以上）
- **Gradle Wrapper**（リポジトリ同梱のため別途インストール不要）

### ソースからのビルド

```bash
git clone https://github.com/kdczyz/Quaybot.git
cd Quaybot
echo "sdk.dir=$HOME/android-sdk" > local.properties

# Debug APK のビルド -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# ユニットテストの実行
./gradlew :app:testDebugUnitTest
```

### クイックセットアップ

1. APK をインストールして **QuayBot** を開き、**設定 → DSH ゲートウェイ** からホストを追加します。
2. **SSH**（ホスト・ポート・ユーザー名・秘密鍵）または **Remote Gateway**（URL・起動トークン）を選択します。
3. **接続テスト** で各ステップの疎通を確認後、チャット画面へ戻ってすぐに対話を開始できます。

> [!TIP]
> 初回接続に成功すると、DSH 設定とセッション履歴が自動で同期されます。認証情報・SSH 秘密鍵・ローカルキャッシュは Android Keystore で暗号化保存されます。

---

## ビルドバリアントとリリース署名

| バリアント | コマンド | 詳細 |
|---|---|---|
| **Debug** | `./gradlew :app:assembleDebug` | 開発向けビルド（約 22 MB、オフライン用 Mermaid 3.2 MB / KaTeX 0.6 MB を同梱） |
| **Release** | `./gradlew :app:assembleRelease` | R8 `minify` + `shrinkResources` を有効化し `Log.d/v/i` を除去。キーストア未設定時は debug 署名にフォールバック |

正式なリリース署名を行う場合は、リポジトリルートに `keystore.properties`（`.gitignore` 対象）を作成してください：

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

> [!NOTE]
> サーバー側の構築には、[`server/`](./server/) 配下の初期化スクリプト、`systemd` / `launchd` サービスユニット、`Caddyfile` テンプレートをご利用いただけます。

---

## セキュリティモデル

| 対象領域 | 保護メカニズム |
|---|---|
| **ゲートウェイ登録情報 / トークン / パスワード** | Android Keystore（`AES256-GCM`）基盤の `EncryptedFile` で暗号化保存。 |
| **SSH 秘密鍵** | 暗号化して永続化。ハンドシェイク認証時のみ専用キャッシュの一時ファイルへ復号し、直後に即時削除。 |
| **SSH ホスト鍵** | **TOFU**（Trust On First Use）で専用 `known_hosts` にピン留め。鍵の不一致を検知すると接続を拒否（設定画面からリセット可能）。 |
| **セッションキャッシュ** | 暗号化保存。1 セッション最大 800 行、全体上限 64 MB で古いものから自動削除。 |
| **自己署名 / 社内 CA 証明書** | TLS 検証緩和は「自己署名 TLS 証明書を許可」を明示的に有効化したゲートウェイのみに厳格分離。 |
| **デスクトップ `secret_*` キー** | メモリ内のみで使用し、**ディスクには一切保存しません**（登録情報・Cookie スナップショットから除外）。 |
| **LAN チャンクブリッジ** | オプトインの実験機能（デフォルト無効）。平文 HTTP で Cookie を転送するため、完全に信頼できる LAN 専用です。 |
| **WebView（Mermaid / KaTeX）** | 100% オフライン内蔵アセット + 厳格な CSP + `securityLevel: 'strict'`。JS Bridge なし、ネットワーク／ファイル／混在コンテンツへのアクセスを遮断。 |
| **ログ保護** | Release ビルドで `Log.d/v/i` を除去し、診断出力内のトークンを自動マスク。 |

---

## 技術スタック

- **言語 / UI**：Kotlin `2.0.20`、Jetpack Compose（BOM `2024.09.02`）、Material 3
- **通信 / SSH**：OkHttp `4.12.0`（HTTP + WebSocket）、JSch（`com.github.mwiede:jsch:0.2.17`）
- **非同期 / シリアライズ**：Kotlinx Coroutines `1.8.1`、Kotlinx Serialization JSON `1.7.2`
- **セキュリティ**：AndroidX Security Crypto（`EncryptedFile` / Android Keystore）

---

## ドキュメント

- [ビルド＆デプロイガイド](./docs/BUILD.md)
- [Bot アバターエンジン（Image-bot / Grok）](./docs/BOT-AVATAR.md)
- [ダーク／ライトテーマ（ダーク・ライト・システム追従、切替時に Activity を再生成しない）](./docs/THEME-DARK-MODE.md)
- [トラブルシューティング＆障害振り返り](./docs/DELIVERY.md)
- [セッションメニュー API マッピング](./docs/SESSION-MENU-API-MAPPING.md) / [設定 API マッピング](./docs/SETTINGS-API-MAPPING.md)
- [`server/`](./server/) — リモート初期化スクリプト、`launchd` / `systemd` ユニット、`Caddyfile`

### CI（継続的インテグレーション）

[`ci/github-actions-android.yml`](./ci/github-actions-android.yml) を `.github/workflows/android.yml` にコピーすると、GitHub Actions でユニットテストと APK ビルドが自動化されます。`gh` でワークフローファイルをプッシュする際は `workflow` スコープを付与してください：

```bash
gh auth refresh -s workflow
```

---

## 既知の制限

- **スキーマ整合性**：DSH `0.2.2-rc.2` の Typert / projection スキーマに準拠しており、実行時のバージョンネゴシエーションは未実装です。サーバー側の更新に伴い一部パネルの追従が必要になる場合があります。
- **LAN ブリッジ**：実験的なオプション機能（デフォルト無効）のため、通常は SSH トンネルまたは TLS ゲートウェイの利用を推奨します。
- **アプリ内ローカライズ**：現在の Android アプリ内 UI 文言は簡体字中国語（`zh`）のみ対応しており、多言語リソース対応は今後の課題です。
- **テスト対象範囲**：ユニットテストは Reducer・パーサー・アバタージオメトリ・状態ロジックを中心に網羅しており、トランスポート層（mux / RPC / ブリッジ）は実機リプレイ検証を主体としています。

---

## コントリビューション

Issue の起票や Pull Request をいつでも歓迎します。バグ報告の際は、DSH バージョン・接続モード（SSH / Gateway）・再現手順をご記載ください。

1. リポジトリをフォークし、機能ブランチを作成します。
2. すべてのユニットテストが通ることを確認します：`./gradlew :app:testDebugUnitTest`
3. 変更内容と検証方法を明記して Pull Request を作成してください。

---

## ライセンス

**MIT License** の下で公開されています。詳細は [LICENSE](./LICENSE) を参照してください。
