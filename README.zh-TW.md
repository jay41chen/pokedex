# Pokédex

[English](README.md)

第一代 151 隻寶可夢的離線優先圖鑑。資料從 [PokéAPI](https://pokeapi.co/) 抓取、存進 Room，抓到就顯示。可以把寶可夢捕捉進口袋、再放生；詳細頁的「Evolves from」（加分項）可以點進前一階段的詳細頁。

<img src="docs/screenshot.png" alt="首頁：上方是已捕捉三隻的 My Pocket，下方是依屬性分列的寶可夢" width="320">

**請先看 [NOTES.md](NOTES.md)**：取捨、砍掉了什麼、怎麼使用 AI（英文）。

## 建置與執行

需求：JDK 17 以上、Android SDK（compileSdk 37、minSdk 26）。使用支援 AGP 9.3 的 Android Studio，或直接用 Gradle wrapper（Gradle 9.5）。

```sh
./gradlew assembleDebug                        # 建置
./gradlew installDebug                         # 安裝到執行中的模擬器或裝置
./gradlew test                                 # 所有 module 的 JVM 測試
./gradlew :data:connectedDebugAndroidTest      # Room instrumented 測試（要先開模擬器）
```

## Module

```mermaid
graph LR
  app[":app<br/>Compose UI、ViewModel、Hilt 接線"] --> domain[":domain<br/>model、repository 介面、use case"]
  data[":data<br/>Room、Retrofit/OkHttp、sync"] --> domain
  app -. "只有 Hilt module" .-> data
```

- `:domain` 是純 Kotlin，不依賴 Android。
- Android 元件 → ViewModel → use case → repository，沒有例外。`:app` 只有 Hilt module 可以 import `:data`。
- sync 只依資料庫裡缺什麼來決定要抓什麼，所以中斷後重開會從中斷的地方接著抓。

## 文件

| 文件 | 內容 |
| --- | --- |
| [NOTES.md](NOTES.md) | 作業要求的六題回答（英文） |
| [docs/design/](docs/design/README.md) | ADR：每個設計決定、考慮過的替代方案與後果（英文） |
| [docs/spec.md](docs/spec.md) | 實作規格、凍結的介面契約、測試清單 |
| [docs/devlog.md](docs/devlog.md) | 開發日誌：起訖時間、AI 產出了什麼、審查抓到什麼、人改了什麼 |

## 已知限制

見 [NOTES.md](NOTES.md) 第 4、5 題。
