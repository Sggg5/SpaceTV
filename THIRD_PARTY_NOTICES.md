# Third-Party Notices

This project (`PicoMyDouyinSpatial`) embeds and interacts with components from the open-source **MyDouyin** project:

- **MyDouyin** (`https://github.com/margbug01/MyDouyin`)
  - License: Apache License 2.0 (`https://github.com/margbug01/MyDouyin/blob/main/LICENSE`)
  - Included native library: `libmydouyin_core.so` (`arm64-v8a`), extracted from the official `v0.3.18` release (`mydouyin-tv-0.3.18-arm64-v8a.apk`).
  - Adapted Kotlin core contract client & models under `dev.margbug.mydouyin.tv.core`.

## DepthFlix for PICO
DepthFlix for PICO - PicoConverter.kt and StereoMatch.java (adapted)
https://github.com/nautymac/DepthFlix-for-PICO/tree/1832a3e3ff70d2b4171bba842f05732e35774e3b

MIT License

Copyright (c) 2026 nautymac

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

---

This licence covers the source code written for this project.

It does NOT cover the Leia CNSDK / LeiaMediaSDK components, which are
proprietary to Leia Inc. and are deliberately absent from this repository.
See README for how to obtain them from your own device.

Third-party libraries used at build time keep their own licences:
  AndroidX Media3 (ExoPlayer)  Apache-2.0
  libVLC for Android           LGPL-2.1-or-later
  FFmpeg                       LGPL-2.1-or-later (as configured here)


