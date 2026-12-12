# Yohaku（余白）

**Yohaku**（取自日語「余白」，象徵紙面上的留白與書寫空間）是一款以 Kotlin 與 Jetpack Compose（Material 3）打造的 Android 離線手寫藍牙輸入板。手機端透過 Google ML Kit 離線辨識手寫筆跡，並以 **BLE Peripheral（GATT Server）** 同時提供標準 HID over GATT 與自訂 UTF-8 通道，讓封閉式 Linux 電子書閱讀器（搭配自製編輯器 **Momoji**）能輕鬆發現、配對並即時接收繁體中文、英文、日文與游標控制指令。

---

## 核心功能

- **離線手寫辨識（Google ML Kit Digital Ink Recognition `19.0.0`）**
  - 預設支援繁體中文（`zh-Hant`），並可即時切換英文（`en-US`）與日文（`ja`）。
  - 內建模型狀態檢查、單鍵下載、失敗重試與刪除管理；模型下載完成後全程離線辨識。
  - 支援候選字列點選送出，以及可調延遲的「停筆自動送出」倒數模式。
- **雙模 BLE Peripheral / GATT Server 架構**
  - **標準相容服務**：同時掛載 Device Information (`0x180A`)、Battery (`0x180F`) 與 HID over GATT (`0x1812`)，解決 Linux / Kobo 藍牙介面過濾非 HID 裝置的問題。
  - **完整 `0x2A4B` Report Map 分段讀取**：於 `onCharacteristicReadRequest` 正確處理 ATT `offset` 參數（回傳 `copyOfRange(offset, size)` 並檢查越界），確保在預設 MTU 23 下與 Linux BlueZ / Bluedroid 穩定配對。
  - **可自訂 UUID 的 Momoji UTF-8 服務**：預設使用 NUS 相容 UUID，並可於設定頁自訂 Service / TX / RX UUID 並立即重啟 GATT Server。
  - **MTU 分包與 Android 13+ API 相容**：自動依連線協商 MTU 以 Unicode 字元邊界安全切分 UTF-8 封包，序列化等待 `onNotificationSent`，並以 `Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU` 分開處理新版與舊版 `notifyCharacteristicChanged`。
- **電子紙墨水極簡介面（E-Ink Ink & Paper）**
  - 暖紙高對比書寫體驗，另提供「深墨夜間模式」供夜間閱讀搭配。
  - 支援米字格、橫線紙、純宣紙三種畫布導引線，以及單步復原、清除、筆跡粗細調整。
  - 內建快捷控制鍵列（方向鍵、空白、退格、換行）與全形／半形常用標點符號列。
  - 支援平板與寬螢幕自動切換為左右分欄（左側手寫板＋右側即時 GATT 除錯面板）。
- **即時 BLE GATT 除錯日誌**
  - 顯示廣播狀態、已掛載服務、已連線裝置位址、協商 MTU 與 HID / UTF-8 CCCD 訂閱狀態。
  - 即時記錄 TX / RX / SYS / ERR 事件與 HEX 原始封包，並附「測試 UTF-8 封包」與「測試 HID 按鍵」診斷按鈕。

---

## BLE GATT 服務規格

### 1. 標準相容 Services（裝置發現與鍵盤控制）

| Service | UUID | Characteristics | 說明 |
| :--- | :--- | :--- | :--- |
| **Device Information** | `0x180A` | `0x2A29` Manufacturer Name<br>`0x2A24` Model Number<br>`0x2A50` PnP ID | 提供裝置名稱與標準 7-byte USB-IF PnP ID。 |
| **Battery Service** | `0x180F` | `0x2A19` Battery Level (`CCCD 0x2902`) | 固定回傳 `100%`（`0x64`）。 |
| **HID over GATT** | `0x1812` | `0x2A4A` HID Information<br>`0x2A4B` Report Map<br>`0x2A4C` HID Control Point<br>`0x2A4D` Report (`CCCD 0x2902`, `Ref 0x2908`)<br>`0x2A4E` Protocol Mode | • `0x2A4A` 固定回傳 `[0x11, 0x01, 0x00, 0x02]`。<br>• `0x2A4B` 提供標準 45-byte 8-byte Keyboard Report Descriptor（`[modifier, reserved, key1..key6]`），支援 `offset` 分段讀取。<br>• 按鍵觸發自動送出按下與全零釋放 Report。 |

### 2. 自訂 Momoji UTF-8 Service（可於設定頁修改）

| 項目 | 預設 UUID | 屬性 | 用途 |
| :--- | :--- | :--- | :--- |
| **Service** | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` | Primary | Momoji 文字傳輸主服務（NUS 相容） |
| **TX Characteristic** | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` | Notify, Read (`CCCD 0x2902`) | 手機傳送 UTF-8 文字與控制序列至 Momoji |
| **RX Characteristic** | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` | Write, Write No Response | 接收 Momoji 回傳的 ACK 或狀態訊息（顯示於除錯日誌） |

### 3. 控制鍵傳輸對照

| 控制鍵 | HID Usage ID (`0x2A4D`) | UTF-8 / ANSI 序列 (`Momoji TX`) |
| :--- | :--- | :--- |
| 退格 (`Backspace`) | `0x2A` | `\u0008` |
| 換行 (`Enter`) | `0x28` | `\n` |
| 空白 (`Space`) | `0x2C` | `" "` |
| 上 / 下 / 左 / 右 | `0x52` / `0x51` / `0x50` / `0x4F` | `\u001B[A` / `\u001B[B` / `\u001B[D` / `\u001B[C` |

---

## 快速開始

### 環境需求
- Android 8.0（API 26）以上且支援 BLE Peripheral 廣播之實機。
- 初次下載 ML Kit 離線語言模型時需短暫連網；下載完成後即可完全離線使用。

### 使用步驟
1. 開啟 **Yohaku**，依上方提示授予藍牙權限（Android 12+ 為 `BLUETOOTH_ADVERTISE` 與 `BLUETOOTH_CONNECT`）並確認藍牙已開啟。
2. 點擊提示條下載所需的離線語言模型（預設 `zh-Hant`）。
3. 點擊右上角 **「啟動廣播」**，App 會依序掛載 4 個 GATT Services 並開始廣播（預設名稱 `Yohaku`）。
4. 在電子書閱讀器藍牙設定中配對連線 `Yohaku`，並由 Momoji 訂閱 TX Characteristic 的 CCCD (`0x2902`)。
5. 若您的 Momoji 使用其他自訂 UUID，請切換至 **「設定」** 頁修改並點擊 **「套用並重啟 GATT Server」**。

---

## 建置與測試

```bash
# 編譯 Debug APK
./gradlew :app:assembleDebug

# 執行單元測試與 Robolectric 測試（驗證 Report Map offset、UTF-8 分包與 HID 映射）
./gradlew :app:testDebugUnitTest
```

### GitHub Actions 自動建置 APK
專案已設定 `.github/workflows/android-ci.yml`，每次 `git push` 或手動觸發 Workflow 時會自動：
1. 還原 `debug.keystore`（由 `debug.keystore.base64` 解碼，若無則自動以 `keytool` 建立）並執行單元測試。
2. 編譯可安裝的 Debug APK（`Yohaku-debug-<commit>.apk`）。
3. 上傳至 GitHub Actions 該次執行頁面的 **Artifacts** 區塊，保留 30 天供直接下載安裝。

---

## 技術棧

- **語言與 UI**：Kotlin、Jetpack Compose、Material 3
- **手寫辨識**：Google ML Kit Digital Ink Recognition (`com.google.mlkit:digital-ink-recognition:19.0.0`)
- **藍牙通訊**：Android `BluetoothGattServer` & `BluetoothLeAdvertiser`
- **本地設定儲存**：Jetpack DataStore Preferences
- **架構與非同步**：MVVM (`AndroidViewModel` + `StateFlow`)、Kotlin Coroutines & Channels

---

## Credits

本專案維護者僅負責提出點子與需求方向，所有實作與程式碼貢獻均歸功於 **Gemini 4 Neon @ Google AI Studio**。

