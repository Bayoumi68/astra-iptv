# Astra · IPTV player for older Android TVs

[Download Astra 1.10 APK](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.10/Astra-1.10.apk) · [Releases](https://github.com/Bayoumi68/astra-iptv/releases) · [العربية](#العربية)

Astra is a remote-first IPTV player for older Android TVs and TV boxes. The **Astra 1.10** APK supports **Android 4.4 KitKat (API 19)** and newer, with **32-bit ARM (`armeabi-v7a`)** and **64-bit ARM (`arm64-v8a`)** in one file. Connect using your own Xtream-compatible provider account.

![Astra 1.9 home screen showing Live TV, Movies, Series and the Continue Watching row](docs/screenshots/home.png)

## Features

- Live TV, movies and series, with categories beside the title list and a details or preview panel on the right.
- Navigation with a D-pad remote. For live channels, press **OK** to preview and **OK** again for full screen.
- **Continue Watching** on the home screen and in title details. The player resumes seekable movies and episodes from their saved position.
- Browse shows by season, resume the last in-progress episode from the series details, and save the whole series to Favorites.
- Search across Live TV, Movies and Series. Open **Find** to search within a section.
- Android playback with an automatic LibVLC fallback, plus playback controls, a seek bar and Fit / Fill picture modes.

[View series details in Astra 1.9](docs/screenshots/series-progress.png). The screenshots use demo titles captured from the app in Android simulation.

## Install and connect

1. Download [Astra-1.10.apk](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.10/Astra-1.10.apk).
2. Copy the APK to a USB drive, then open it in the TV's file manager. Allow the installation if Android prompts you.
3. Open **Astra**. In **Account**, enter your server URL, username and password, or choose **Choose account .txt from USB**. You can also open or share the text file with Astra from your TV's file manager.
4. Press **Connect** after the three fields are filled.

Put each setting on its own line in the text file, using your provider's values. `example.com` and the values below are placeholders.

```text
server=https://example.com:8443
username=YOUR_USERNAME
password=YOUR_PASSWORD
```

## Build from source

Install JDK 21, Android SDK Platform 34, Android SDK Build Tools 36.0.0 and Android SDK Platform-Tools. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the Android SDK directory. Run the included Gradle wrapper from the repository root.

```sh
./gradlew :app:assembleDebug
```

Windows PowerShell also supports the same task.

```powershell
.\gradlew.bat :app:assembleDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Use `:app:assembleRelease` to build an unsigned release and sign it with your own Android signing key. The published APK has package ID `com.egtv.one`. Android uses the package ID and signing certificate to identify in-place updates.

The playback and TLS dependencies are documented in [Third-party notices](THIRD_PARTY_NOTICES.md).

## العربية

**Astra** مشغّل IPTV للتلفزيونات وأجهزة TV Box القديمة وبيشتغل بالريموت. نسخة **1.10** بتدعم **Android 4.4 KitKat** وأحدث، وفيها **ARM ‏32-bit** و**ARM ‏64-bit** في ملف APK واحد.

1. [نزّل الـAPK](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.10/Astra-1.10.apk)، وانقله على فلاشة وافتحه من مدير الملفات على التلفزيون.
2. افتح **Astra**. من **Account** اكتب بيانات حسابك عند مزوّد الخدمة، أو اختار ملف **TXT** من الفلاشة. اكتب `server` و`username` و`password` كل واحد في سطر بالشكل الموضّح فوق، من غير فواصل.
3. اضغط **Connect**. هتلاقي القنوات والأفلام والمسلسلات، والبحث والمفضّلة وصف **Continue Watching** عشان تكمّل من مكان ما وقفت.

Created by [Bayoumi](https://github.com/Bayoumi68).
