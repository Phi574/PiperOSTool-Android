# Third-party notices

PiperOS Tool's original application source is licensed under GPL-3.0-only; see
the repository-level `LICENSE` and `COPYRIGHT`. This does not relicense the
separately identified components below. Each component keeps its own license
and required notices. GPL-3.0-only is the license for this project; MIT is not
a second license for the whole application.

## REAndroid APK Editor libraries

The bundled `app/libs/reandroid-*.jar` artifacts are from REAndroid APK Editor
and are licensed under Apache License 2.0. The accompanying license text is at
`third_party/REAndroid-APKEditor/LICENSE`.

## Android APK Signature Scheme verifier

`app/libs/apksig-v32-37.0.0.jar` is the `apksigner.jar` artifact from Android
SDK Build Tools 37.0.0. It contains the `com.android.apksig` verifier, the
apksigner command-line classes, and bundled `org.conscrypt` classes; the app
uses the verifier API to check APK Signature Scheme v3.2. The apksig source is
`https://android.googlesource.com/platform/tools/apksig/`; the Conscrypt source
is `https://android.googlesource.com/platform/external/conscrypt/`. Both are
licensed under Apache License 2.0; see
`third_party/android-apksig/LICENSE`.

## Macintosh Skeletal Filled font

`app/src/main/res/font/macintosh_skeletal_filled.otf` is from the
user-provided Macintosh Skeletal Filled font archive. Its letterforms derive
from Apple's Macintosh Skeletal font. The archive's license limits use to
personal, non-commercial purposes; see `third_party/macintosh-skeletal/LICENSE`.

## LiquidGlass for Android

Historical component used in earlier PiperOS Tool releases; it is not included
in the current 3.6.3.PRE source tree or APK.

Source: https://github.com/QWEA0/Liquid-Glass-Android

MIT License

Copyright (c) 2025-2026 pandadog

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Flaticon interface icons

The application UI includes PNG icons downloaded from Flaticon under the
Flaticon Free License (attribution required):

- Code Terminal by Muhammad Ali: https://www.flaticon.com/free-icon/code-terminal_8099675
- Terminal by Cap Cool: https://www.flaticon.com/free-icon/terminal_10769879
- Home by HideMaru: https://www.flaticon.com/free-icon/home_17766417
- Settings Gear Icon by Qonita: https://www.flaticon.com/free-icon/settings-gear-icon_6107019
- File Folder by Magnific: https://www.flaticon.com/free-icon/file-folder_66742
- Lock by Anggara: https://www.flaticon.com/free-icon/lock_5993673
- Play by IconKanan: https://www.flaticon.com/free-icon/play_3998329
- Remote Control by Freepik: https://www.flaticon.com/free-icon/remote-control_199062
- Magnifying Glass: https://www.flaticon.com/free-icon/magnifying-glass_2240
- Back Arrow: https://www.flaticon.com/free-icon/back_271220
- Close: https://www.flaticon.com/free-icon/close_1828778
- More: https://www.flaticon.com/free-icon/more_512142
- Delete: https://www.flaticon.com/free-icon/delete_1214428
- Download: https://www.flaticon.com/free-icon/download_724933
- QR Code: https://www.flaticon.com/free-icon/qr-code_241521
- Globe: https://www.flaticon.com/free-icon/globe_1006771
- Image: https://www.flaticon.com/free-icon/image_2659360
- Audio: https://www.flaticon.com/free-icon/audio_727245
- Video: https://www.flaticon.com/free-icon/video_1179120
- Archive: https://www.flaticon.com/free-icon/archive_149953
- Copy: https://www.flaticon.com/free-icon/copy_1621635
- Move: https://www.flaticon.com/free-icon/move_3140742
- Rename: https://www.flaticon.com/free-icon/rename_1159633
- Location Pin: https://www.flaticon.com/free-icon/location_684908
- Fullscreen: https://www.flaticon.com/free-icon/fullscreen_2089671
- Pause: https://www.flaticon.com/free-icon/pause_2404385
- Next: https://www.flaticon.com/free-icon/next_318476
- Previous: https://www.flaticon.com/free-icon/previous_318477
- Shuffle: https://www.flaticon.com/free-icon/shuffle_149125
- Repeat: https://www.flaticon.com/free-icon/repeat_271225
- Stop: https://www.flaticon.com/free-icon/stop_61112

Flaticon license: https://www.flaticon.com/license/license.pdf

## AirPlay receiver

The AirPlay receiver sources and native libraries are derived from
`jqssun/android-airplay-server` v0.0.31 and are licensed under GPL-3.0. See
`third_party/airplay_receiver/NOTICE.md` for upstream attribution and source
references, and `third_party/airplay_receiver/LICENSE` for the license text.

## Other build dependencies

External libraries declared in `app/build.gradle.kts` and
`gradle/libs.versions.toml` remain subject to their respective upstream
licenses and terms. Those files identify the declared dependencies and
versions; this notice does not change their licenses.
