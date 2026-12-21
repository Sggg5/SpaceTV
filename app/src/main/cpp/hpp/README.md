# HPP 1 video-source runtime

This subtree vendors the core of https://github.com/bellard/quickjs (VERSION 2026-06-04, MIT).
The APK includes the license in assets/QuickJS-LICENSE.txt. No libc module, filesystem or external module loader is registered.
The Android build packages the arm64 library from jniLibs. Rebuild it from this directory in PowerShell after editing the native code.

```powershell
$nd = "$env:LOCALAPPDATA/Android/Sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/windows-x86_64/bin"
& "$nd/clang.exe" --target=aarch64-linux-android35 -D_GNU_SOURCE '-DCONFIG_VERSION="2026-06-04"' -O2 -fPIC -shared -fvisibility=hidden '-Wl,-z,max-page-size=16384' '-Wl,-Bsymbolic' -o ../../jniLibs/arm64-v8a/libhppjs.so hpp.c quickjs.c dtoa.c libregexp.c libunicode.c cutils.c -lm
```

Import only trusted plugins. Each call gets a new in-process JS runtime, not a separate OS process. Only the HTTP and text-setting subset in HppJs.kt is implemented.
