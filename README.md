# 古神之印 Elder Blaze for Android

[中文](#中文) · [English](#english)

![遊戲畫面](screenshots/zh.png)

## 中文

**《古神之印》**（Elder Blaze）的非官方 Android 版。原作是 NIHON CREATE 在 1998 年推出的 Windows 地下城遊戲。

本專案由 AI 協助重製：Claude 分析原版 Windows 程式（逆向工程），再用 Java 重新寫成手機遊戲，不是模擬器。支援中文、英文、日文，可離線遊玩。

**這裡只有程式碼。** 不含原版的圖片、音樂、音效和遊戲檔案，也不提供下載。您需要有自己的《古神之印》，安裝工具會從您的遊戲檔案製作所需的內容。

### 需要準備

- 繁體中文版《古神之印》（1.10 版），先在 Windows 上安裝好
- 日文版《Elder Blaze》（可省略；沒有的話，遊戲內的日文無法正常顯示）
- Mac 電腦（只在 macOS 上測試過）
- Python 3、JDK 17 或更新版本
- Android SDK：`build-tools 34.0.0` 和 `platform android-34`（可用 Android Studio 安裝）
- Android 7.0 或更新版本的手機

### 執行方法

1. 下載本專案，並在專案資料夾裡建立 `original/zh`。
2. 把已安裝的中文版遊戲檔案複製進去，讓它看起來像這樣（日文版則放在 `original/ja`）：

   ```
   original/zh/E_Blaze1.exe
   original/zh/GRP/
   original/zh/BGM/
   original/zh/SE/
   ```

3. 製作圖片、聲音和文字（約需一到兩分鐘）：

   ```bash
   python3 setup.py
   ```

4. 建立 App：

   ```bash
   bash build.sh
   ```

5. 開啟手機的 USB 偵錯，接上電腦後安裝：

   ```bash
   adb install -r build/elder-blaze-prototype.apk
   ```

如果找不到 Java 或 Android SDK，請設定 `JAVA_HOME` 和 `ANDROID_HOME`。

請不要公開或分享您做出來的 APK，裡面含有原版遊戲的內容。

### 操作

- 左邊搖桿：轉向；點中間：搜尋
- 「移動」：往面對的方向走；「攻擊」：攻擊前方的敵人
- 右上角「選單」：設定、搖桿、說明、作弊碼、回標題畫面；遊戲會自動存檔
- 「選單」下面的「作弊」：直接點選作弊碼；清單裡也可以自己輸入
- 伙伴說明（形態、技能、忠誠、指令）：伙伴視窗的「說明」，或「選單」→「說明」→「伙伴說明」
- 作弊碼（大小寫都可以）。迷宮裡：UP 升一級，LV2–LV29 升到該級，PET2–PET29 伙伴升到該級，HEAL 全部恢復，REVIVE 伙伴復活，
  BREAD 五個麵包，GOLD 一萬金幣，DROP 掉三件裝備，GEAR 身上裝備 +5，KNOW 全部鑑定，MAP 全圖，KILL 清空怪獸，LOVE 伙伴忠誠全滿，SKILL 伙伴常用技能（再用一次恢復），GO1–GO61 到該層。
  哪裡都可以：GOD 無敵，FULL 不餓不累（再輸入一次關閉），FTAWON 開放全部職業。出發前（按住主角頭像兩秒）：B0–B99 伙伴點數

### 說明

這是非營利的愛好者專案，僅供個人使用和學習，與原製作公司無關，也未經其授權。《古神之印》（Elder Blaze）及其圖像、音樂和文字的權利屬於原權利人。Copyright 1998 NIHON CREATE.

有問題，或您是權利人並希望移除內容，請在 GitHub 開一個 issue。

---

## English

![The game](screenshots/en.png)

An unofficial Android version of **Elder Blaze** (古神之印 in Chinese), a 1998 Windows dungeon game by NIHON CREATE.

It was rebuilt with AI: Claude read the original Windows program (reverse engineering) and rewrote the game in Java. It is not an emulator. It plays offline, in Chinese, English and Japanese.

**This is the code only.** The original's pictures, music, sounds and game files are not here and are not offered for download. You need your own copy of Elder Blaze; the setup tool makes what the app needs from it.

### What you need

- The Traditional Chinese version, 古神之印 (version 1.10), already installed on Windows
- The Japanese version (optional; without it, the game's Japanese text will not show properly)
- A Mac (only tested on macOS)
- Python 3, and JDK 17 or newer
- The Android SDK with `build-tools 34.0.0` and `platform android-34` (Android Studio can install both)
- A phone with Android 7.0 or newer

### How to run it

1. Download this project and make a folder named `original/zh` inside it.
2. Copy the installed Chinese game into it, so that it looks like this (the Japanese version goes in `original/ja`):

   ```
   original/zh/E_Blaze1.exe
   original/zh/GRP/
   original/zh/BGM/
   original/zh/SE/
   ```

3. Make the pictures, sounds and text (takes a minute or two):

   ```bash
   python3 setup.py
   ```

4. Build the app:

   ```bash
   bash build.sh
   ```

5. Turn on USB debugging on the phone, connect it, and install:

   ```bash
   adb install -r build/elder-blaze-prototype.apk
   ```

If Java or the Android SDK is not found, set `JAVA_HOME` and `ANDROID_HOME`.

Please do not publish or share the APK you build: it contains the original game's content.

### Controls

- Stick on the left: turn; tap its middle: search
- MOVE: walk the way you face; ATTACK: strike the enemy in front
- MENU at the top right: options, stick, help, back to the title; the game saves itself

To change the language, open 設定 on the first screen.

### About

This is a non-profit fan project for personal use and study. It is not connected with or approved by the original makers. Elder Blaze and its art, music and text belong to their owners. Copyright 1998 NIHON CREATE.

Questions, or you own the rights and want something removed? Please open an issue on GitHub.
