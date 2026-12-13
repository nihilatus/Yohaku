# Yohaku（余白）

**Yohaku**（取自日語「余白」，象徵紙面上的留白與書寫空間）是一款以 Kotlin 與 Jetpack Compose（Material 3）打造的 Android 離線手寫藍牙輸入板。手機端透過 Google ML Kit 離線辨識手寫筆跡，並以 **BLE Peripheral（GATT Server）** 同時提供標準 HID over GATT 與自訂 UTF-8 通道，讓封閉式 Linux 電子書閱讀器（搭配自製編輯器 **Momoji**）能輕鬆發現、配對並即時接收繁體中文、英文、日文與游標控制指令。

---

## 核心功能

- **離線手寫辨識（Google ML Kit Digital Ink Recognition `19.0.0`）**
  - 預設支援繁體中文（`zh-Hant`），並可即時切換英文（`en-US`）與日文（`ja`）。
  - 內建模型狀態檢查、單鍵下載、失敗重試與刪除管理；模型下載完成後全程離線辨識。
  - **筆跡版本控制（Stroke Revision）與競態防護**：每次落筆、移動、收筆、復原、清除或切換語言都會推進版本號並取消過期辨識工作，確保舊辨識結果不會覆蓋新畫布或觸發錯誤自動送出。
- **雙模 BLE Peripheral / GATT Server 架構**
  - **標準相容服務**：同時掛載 Device Information (`0x180A`)、Battery (`0x180F`，回報手機實際電量) 與 HID over GATT (`0x1812`)。
  - **完整 `0x2A4B` Report Map 分段讀取**：於 `onCharacteristicReadRequest` 正確處理 ATT `offset` 參數（回傳 `copyOfRange(offset, size)` 並檢查越界），確保在預設 MTU 23 下與 Linux BlueZ / Bluedroid 穩定配對。
  - **可自訂 UUID 的 Momoji UTF-8 服務**：預設使用 NUS 相容 UUID，TX Characteristic 採純 `Notify`（移除 `READ` 權限），避免未授權裝置輪詢最後一次文字。
  - **受信任裝置與單一目標輸出**：連線後需於 GATT 日誌授權信任目標閱讀器，文字與控制鍵僅送往單一已授權目標，不對所有連線裝置廣播。
  - **可靠傳輸狀態機**：區分 `QUEUED`、`TRANSMITTING`、`TRANSMITTED`（BLE Stack 回報）、`ACKNOWLEDGED`（需 Momoji v1 協定）與 `FAILED`。佇列滿載會明確拒絕並回報錯誤；`onNotificationSent` 逾時絕不視為成功，會進入 `Desynchronized` 狀態並主動重置連線以防遲到 callback 污染後續封包。
  - **預設隱私保護**：除錯日誌預設僅記錄位元組數與遮罩 MAC 位址（`AA:BB:••:••:EE:FF`），不保存手寫明文與 HEX；如需封包診斷可手動開啟「詳細封包日誌」。
- **電子紙墨水極簡介面（E-Ink Ink & Paper）**
  - 暖紙高對比書寫體驗，另提供「深墨夜間模式」供夜間閱讀搭配。
  - 內建快捷控制鍵列（方向鍵、空白、退格、換行）與全形／半形常用標點符號列。
  - 支援平板與寬螢幕自動切換為左右分欄（左側手寫板＋右側即時 GATT 除錯面板）。

---

## BLE GATT 服務規格

### 1. 標準相容 Services（裝置發現與鍵盤控制）

| Service | UUID | Characteristics | 說明 |
| :--- | :--- | :--- | :--- |
| **Device Information** | `0x180A` | `0x2A29` Manufacturer Name<br>`0x2A24` Model Number<br>`0x2A50` PnP ID | 提供裝置資訊與標準 7-byte USB-IF PnP ID。 |
| **Battery Service** | `0x180F` | `0x2A19` Battery Level (`CCCD 0x2902`) | 讀取 Android 裝置實際電池電量（0–100%），並於訂閱時隨電量變化推送更新。 |
| **HID over GATT** | `0x1812` | `0x2A4A` HID Information<br>`0x2A4B` Report Map<br>`0x2A4C` HID Control Point<br>`0x2A4D` Report (`CCCD 0x2902`, `Ref 0x2908`)<br>`0x2A4E` Protocol Mode | • `0x2A4A` 固定回傳 `[0x11, 0x01, 0x00, 0x02]`。<br>• `0x2A4B` 提供標準 45-byte 8-byte Keyboard Report Descriptor，支援 `offset` 分段讀取。<br>• 按鍵觸發以單一 Transaction 連續送出按下與全零釋放 Report。 |

### 2. 自訂 Momoji UTF-8 Service（可於設定頁修改）

| 項目 | 預設 UUID | 屬性 | 用途 |
| :--- | :--- | :--- | :--- |
| **Service** | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` | Primary | Momoji 文字傳輸主服務（NUS 相容） |
| **TX Characteristic** | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` | **Notify Only** (`CCCD 0x2902`) | 手機傳送 UTF-8 文字與控制序列至已授權目標 Momoji（已移除 `READ` 權限） |
| **RX Characteristic** | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` | Write, Write No Response | 接收已授權 Momoji 回傳的訊息或 v1 協定 ACK/NACK/Capability |

### 3. 控制鍵傳輸對照

| 控制鍵 | HID Usage ID (`0x2A4D`) | UTF-8 / ANSI 序列 (`Momoji TX`) |
| :--- | :--- | :--- |
| 退格 (`Backspace`) | `0x2A` | `\u0008` |
| 換行 (`Enter`) | `0x28` | `\n` |
| 空白 (`Space`) | `0x2C` | `" "` |
| 上 / 下 / 左 / 右 | `0x52` / `0x51` / `0x50` / `0x4F` | `\u001B[A` / `\u001B[B` / `\u001B[D` / `\u001B[C` |

---

## 已知限制與設計說明

### 1. Android BLE 廣播名稱限制
Android BLE Peripheral API（`BluetoothLeAdvertiser`）無法獨立設定僅屬於單一 App 的廣播裝置名稱，只能夾帶系統層級的 `BluetoothAdapter.name`。為避免未經明確告知就修改整支手機的藍牙裝置名稱，**Yohaku 不再改寫 `BluetoothAdapter.name`**，廣播將沿用手機目前的系統藍牙名稱，並透過主封包 HID (`0x1812`) 與 ScanResponse 自訂 Momoji Service UUID 協助辨識。

### 2. 端到端應用層 ACK 與 Momoji 相容性
- **預設模式（`LEGACY_RAW_UTF8`）**：與既有 Momoji 完全相容，維持純 UTF-8 分包格式。在此模式下，Yohaku 狀態 `TRANSMITTED` **僅代表 Android BLE Stack 回報通知已送出，尚未具備遠端 Momoji 應用層接收確認（End-to-End ACK）**。
- **可選 v1 協定（`V1_FRAMED_ACK`，需 Momoji 端配合更新）**：Yohaku 已實作可版本化的封包編解碼與重送去重機制（Magic `0x59 0x48` + Version `0x01` + Type `DATA/ACK/NACK/CAP` + `messageId` + `chunkIndex` + `totalChunks`）。唯有當已授權的 Momoji 透過 RX Characteristic 送出 Capability 封包（`59 48 01 04 01`）時，Yohaku 才會針對該連線切換至 v1 模式，並於收到對應 ACK 後才標記 `ACKNOWLEDGED`。

### 3. 前景生命週期模型
Yohaku 為互動式手寫輸入板，定位為前景使用，不常駐背景 Foreground Service：
- 切換背景（`ON_STOP`）時會自動取消待執行之手寫辨識與自動送出計時器；若當前無已連線裝置，亦會暫停閒置廣播以節省電量並避免系統休眠造成狀態卡死。
- 恢復前景（`ON_RESUME`）或系統藍牙重新開啟時，會重新檢查硬體狀態並在必要時自動恢復廣播。

### 4. 正式上架前專案識別檢查清單
為避免影響既有安裝與更新，本次穩定性修訂刻意保留既有 `namespace`（`com.example`）與 `applicationId`。正式發布前建議獨立規劃遷移：
- 正式 `namespace` 與 `applicationId`（例如自有網域反向命名）
- `versionCode` / `versionName` 版號管理策略
- 正式 Release Upload Keystore 與 Play App Signing 設定

---

## 建置與測試

```bash
# 編譯 Debug APK
./gradlew :app:assembleDebug

# 執行單元測試與 Robolectric 測試
./gradlew :app:testDebugUnitTest
```

### GitHub Actions 自動建置與一致簽章
`.github/workflows/android-ci.yml` 優先從 GitHub Actions Secret `DEBUG_KEYSTORE_BASE64` 還原固定測試簽章（次選專案內 `debug.keystore.base64`），並於建置日誌印出憑證 `SHA256` 指紋，確保連續兩次 CI 產出的 Debug APK 可直接覆蓋更新安裝。

> **實機 BLE 測試狀態**：目前自動化 CI 僅涵蓋 JVM 單元測試與 Robolectric UI 測試（以 Fake Transport / Fake Recognition Engine 驗證佇列、逾時、遲到 callback、斷線重置、MTU 變更與筆跡版本競態）。真實 Android 硬體與 Kobo / Momoji 跨裝置 BLE 連線、四個 Service 註冊、CCCD 訂閱、繁中傳輸與休眠恢復仍需於實機環境進行整合驗證。

---

## 技術棧

- **語言與 UI**：Kotlin、Jetpack Compose、Material 3
- **手寫辨識**：Google ML Kit Digital Ink Recognition (`com.google.mlkit:digital-ink-recognition:19.0.0`)
- **藍牙通訊**：Android `BluetoothGattServer` & `BluetoothLeAdvertiser`
- **本地設定儲存**：Jetpack DataStore Preferences
- **架構與非同步**：MVVM (`AndroidViewModel` + `StateFlow`)、Kotlin Coroutines & Channels
