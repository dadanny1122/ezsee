# Ezsee

Ezsee 是一個 Android 桌面小工具 App，讓你在主畫面快速看到並開啟 Claude 與 Gemini 的對話。

## 功能

- **Claude 小工具**：在主畫面列出對話，點一下直接開啟
- **Glow 小工具**：發光風格的快捷小工具
- **設定精靈**：第一次開啟時引導完成設定
- **同步與匯入**：從網站或分享連結把對話加入小工具
- **分享到小工具**：在其他 App 按「分享」即可加入
- **邊緣發光**：透過無障礙服務顯示螢幕邊緣光效（需手動開啟權限）

## 環境需求

- Android Studio（最新版）
- Android 16 以上（minSdk 36）

## 建置

```
./gradlew assembleDebug
```

正式版簽章金鑰不在此 repo 中，請自行在本機設定，切勿提交 `*.jks`、`*.keystore` 或 `keystore.properties`。
