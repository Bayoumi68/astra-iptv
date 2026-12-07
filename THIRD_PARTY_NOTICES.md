# Third-party notices

## LibVLC for Android 3.6.0

Astra 1.9 includes the unmodified VideoLAN library published as `org.videolan.android:libvlc-all:3.6.0` under the [GNU Lesser General Public License version 2.1](licenses/LGPL-2.1.txt). Copyright © the VLC authors and VideoLAN.

- [Published library and source JAR](https://repo.maven.apache.org/maven2/org/videolan/android/libvlc-all/3.6.0/)
- [VideoLAN release build scripts](https://github.com/videolan/vlc-android/tree/libvlc-3.6.0/buildsystem)
- [Android JNI bindings and native build scripts at the VLC 3 pin](https://code.videolan.org/videolan/libvlcjni/-/tree/05d76f37559e2a2e5cd4248053a76ceff5a523e1)
- [VideoLAN VLC source](https://code.videolan.org/videolan/vlc). The native library in the APK reports `3.0.21-1-87-gcf51bcd799`.

To build Astra with a modified LibVLC, build the Android AAR with the upstream scripts, replace the `org.videolan.android:libvlc-all` dependency in `app/build.gradle` with the local AAR, then build and sign your own APK using the README instructions.

## Conscrypt for Android 2.5.2

Astra 1.9 includes `org.conscrypt:conscrypt-android:2.5.2` under the [Apache License 2.0](licenses/Apache-2.0.txt). See the [Conscrypt notice](licenses/Conscrypt-NOTICE.txt) and the [source at tag 2.5.2](https://github.com/google/conscrypt/tree/2.5.2).

## Gradle Wrapper 9.1.0

The included Gradle Wrapper comes from [Gradle 9.1.0](https://github.com/gradle/gradle/tree/v9.1.0) and is distributed under the [Apache License 2.0](licenses/Apache-2.0.txt).
