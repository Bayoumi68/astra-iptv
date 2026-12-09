# Astra · IPTV player for older Android TVs and phones

[Download Astra 1.21 APK](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.21/Astra-1.21.apk) · [Astra 1.21 release notes](https://github.com/Bayoumi68/astra-iptv/releases/tag/v1.21) · [All releases](https://github.com/Bayoumi68/astra-iptv/releases) · [العربية](#العربية)

Astra is a remote-first IPTV player for older Android TVs and TV boxes, with touch controls on phones and tablets. It supports **Android 4.4 KitKat (API 19)** and newer. One APK includes **32-bit ARM (`armeabi-v7a`)**, **64-bit ARM (`arm64-v8a`)**, and **x86-64 (`x86_64`)** for compatible emulators. Connect using your own Xtream-compatible provider account.

## Features

- **Live TV** brings categories, the programme guide, and the channel preview together. Press **OK** to preview and **OK** again to continue the same playback session in full screen.
- **Movies and series.** Browse movies by category and shows by season and episode. Save an entire series to **Favorites** and resume the latest in-progress episode from the series page.
- **Continue Watching** shows saved progress on the home screen and in title details. Seekable movies and episodes resume from their saved position.
- **Automatic reconnection.** When the connection returns during playback, Astra reopens the same live channel or resumes a seekable movie or episode from the last known position.
- **Playback controls.** Press OK on the video or tap it to pause and focus Pause / Play. Use the Play button to resume. Back closes the open list or playback controls one level at a time.
- **Search** covers Live TV, Movies and Series. Open **Find** to filter within a section. Phones can use their system keyboard, and the TV keyboard includes **Backspace**.
- **Remote and touch controls** support D-pad navigation and mobile portrait and landscape layouts.
- **Playback** uses Android's player with automatic LibVLC fallback. Full-screen controls include channel navigation, a title queue, a seek bar for seekable videos, and Fit / Fill picture modes.

## TV interface examples

These screenshots show the Astra 1.18 home screen and season browser with demo titles.

![Astra 1.18 TV home screen with Live TV, Movies, Series and Continue Watching](docs/screenshots/home.png)

[View season folders and saved episode progress in Astra 1.18](docs/screenshots/series-progress.png).

## Install and connect

1. Download [Astra-1.21.apk](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.21/Astra-1.21.apk).
2. On a TV or TV box, copy the APK to a USB drive and open it in the file manager. On a phone or tablet, open the downloaded APK. Allow the installation if Android prompts you.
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

**Astra** مشغّل IPTV للتلفزيونات وأجهزة TV Box القديمة، ويدعم الريموت واللمس على الموبايل والتابلت. نسخة **1.21** بتدعم **Android 4.4 KitKat** وأحدث، وفيها **ARM ‏32-bit** و**ARM ‏64-bit** و**x86-64** في ملف APK واحد.

1. [نزّل Astra 1.21 APK](https://github.com/Bayoumi68/astra-iptv/releases/download/v1.21/Astra-1.21.apk). افتحه مباشرةً على الموبايل، أو انقله على فلاشة وافتحه من مدير الملفات على التلفزيون.
2. افتح **Astra**. من **Account** اكتب بيانات حسابك عند مزوّد الخدمة، أو اختار ملف **TXT** من الفلاشة. اكتب `server` و`username` و`password` كل واحد في سطر بالشكل الموضّح فوق، من غير فواصل.
3. اضغط **Connect**. هتلاقي القنوات والأفلام والمسلسلات، والبحث والمفضّلة وصف **Continue Watching** عشان تكمّل من مكان ما وقفت.

على التلفزيون، اضغط **OK** للمعاينة واضغطه تاني عشان تكبّر نفس البث.

أثناء المشاهدة، اضغط **OK** أو المس الفيديو عشان توقفه مؤقتًا وينتقل التركيز لزر **Pause / Play**. زر **Play** بيكمّل التشغيل، وزر **Back** بيقفل مستوى واحد في كل مرة.

لو الاتصال قطع أثناء التشغيل، Astra هيفتح نفس القناة أول ما الاتصال يرجع. الفيلم أو الحلقة هيكمّلوا من آخر موضع معروف لو الفيديو بيدعم الاستئناف.

تقدر تبحث في القنوات والأفلام والمسلسلات كلها، أو تستخدم **Find** جوّه قسم واحد. المسلسلات متقسّمة لمواسم وحلقات، والمفضّلة بتحفظ المسلسل نفسه. تقدّم المشاهدة بيظهر على الشاشة الرئيسية وفي تفاصيل العنوان.

Created by [Bayoumi](https://github.com/Bayoumi68).
