# Partita Mobile & Watch Companion + Relay

Android 手机端、Wear OS 手表端与自建加密中转服务仓库，配合 [Partita 桌面端](https://github.com/by107-xun/soul-link) 使用。

- 开源协议：[MIT License](./LICENSE)

---

## 目录结构

| 目录 | 说明 |
|---|---|
| `android/core/` | 共享网络协议、配对凭据、加密校验、快递与录音过滤逻辑（含 JVM 单元测试） |
| `android/app/` | Android 手机伴侣 App（聊天、语音、提醒同步、随身录音、快递识别、便签、多页扫描、AR 合影、Health Connect 健康同步） |
| `android/watch/` | Wear OS / Android 手表伴侣 App（快捷聊天、语音、提醒、智能盯守、日报、传感器与表盘） |
| `relay/` | 可选 TLS WebSocket 加密中转服务（Python，支持证书指纹钉扎，用于外出 4G/5G 连接家中电脑） |

---

## 本地构建 Android APK

环境要求：JDK 21、Android SDK（API 35）。

```bash
cd android

# 编译手机端与手表端 Debug APK
./gradlew :app:assembleDebug :watch:assembleDebug

# 运行核心模块单元测试
./gradlew :core:testDebugUnitTest
```

### Release 签名构建

Release 构建要求通过环境变量提供签名配置（未提供时构建会主动失败，避免产出无法安装的未签名包）：

```bash
export PARTITA_KEYSTORE_PATH=/path/to/release.keystore
export PARTITA_KEYSTORE_PASSWORD=...
export PARTITA_KEY_ALIAS=...
export PARTITA_KEY_PASSWORD=...
./gradlew :app:assembleRelease :watch:assembleRelease
```

---

## 可选：部署公网中转服务（`relay/`）

同一局域网下手机/手表可直接连接电脑，无需部署中转。如需在外出移动网络下保持连接，可在自有 Linux 服务器运行 `relay/`：

```bash
cd /opt/partita-relay
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt

# 生成自签证书并记录输出的 SHA-256 指纹
./make-cert.sh <your-server-public-ip>

# 准备 config.json（切勿提交到仓库）并启动
./run.sh
```

如需开机自启与保活，可添加到当前用户的 `crontab -e`：

```cron
* * * * * /opt/partita-relay/run.sh
@reboot   /opt/partita-relay/run.sh
```
