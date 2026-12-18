# 🎓 高中智能學習平板系統（Kiosk 專注版）

專為平板（如 `Lenovo Tab M8 TB300FU`、`minSdkVersion 26 / targetSdkVersion 33`）打造的 **100% 原生 Android 學習與防分心鎖機系統**。零第三方肥大套件依賴，無內建瀏覽器與外部網址跳轉，徹底杜絕學生於學習期間開啟 YouTube 或其他娛樂網站。

---

## ✨ 核心功能

1. **🔒 Kiosk 專注鎖機模式 (`StudyDeviceAdminReceiver` + `Lock Task Mode`)**
   - 支援 Android **Device Owner** 與 **Lock Task** 鎖機：鎖定 Home 鍵、最近任務切換與返回鍵，需由家長／管理員輸入 PIN 碼（以隨機鹽值 + SHA-256 雜湊儲存）方可解除鎖定或修改設定。
   - 應用程式內無任何 `WebView` 與外部超連結跳轉，系統強制僅允許 `https://` 雲端白名單代理端點。
2. **📚 高中四科離線學習與隨堂測驗 (`StudyDatabaseHelper`)**
   - 內建 **國文、英文、地科、數學** 核心教材與重點整理，採 100% 參數化 SQLite 查詢（防止 SQL Injection）。
   - 內建四科隨堂測驗與即時詳解，無網路亦可完整學習。
3. **🔤 英漢翻譯（離線字典 + AI 語境解析）**
   - 離線可查詢內建高中核心單字庫（詞性、音標、釋義、例句）。
   - 連線時可透過管理員設定的雲端代理端點呼叫 AI 進行句子翻譯與文法解析。
4. **📐 數學分步解題教學 + 手寫算式草稿紙**
   - 離線題庫採 **漸進式引導（提示 1 → 提示 2 → 完整推導與答案）**，避免直接抄答案。
   - 內建觸控手寫算式草稿紙（`ScratchpadView`），可直接於平板上演算。
   - 支援透過受控 AI 助教進行「分步驟引導解題」。
5. **🤖 受控 AI 課業助教 (`StudyCloudClient` + `google_apps_script_Code.gs`)**
   - API 金鑰僅存放於雲端 Google Apps Script 指令碼屬性（`GEMINI_API_KEY`），**絕不寫死於 App 程式碼中**。
   - AI 系統提示詞嚴格限制僅回答高中「國文、英文、地科、數學」課業問題。

---

## 🛠️ 編譯、安裝與啟用 Kiosk 鎖機

### 1. 編譯並安裝 APK
```powershell
powershell -ExecutionPolicy Bypass -File .\build_and_install.ps1
```

### 2. 啟用完整 Device Owner Kiosk 鎖機（建議）
> 注意：Android 規範要求裝置在設定 Device Owner 前不可存在已登入的 Google 帳號（可在平板重置後、尚未登入帳號前透過 USB 偵錯執行）。
```powershell
powershell -ExecutionPolicy Bypass -File .\build_and_install.ps1 -SetDeviceOwner
```
或手動執行：
```powershell
adb shell dpm set-device-owner com.study.tablet/.StudyDeviceAdminReceiver
```

### 3. 設定雲端教材同步與 AI 助教
1. 將 `google_apps_script_Code.gs` 部署至 Google 試算表的 Apps Script，並於「指令碼屬性」設定 `GEMINI_API_KEY`。
2. 開啟平板 App 右上角「⚙️ 管理員」，首次進入請設定 4~8 位數管理員 PIN 碼。
3. 貼入 `https://script.google.com/macros/s/.../exec` 端點網址並儲存，即可點選「🔄 同步教材」與使用 AI 助教。
