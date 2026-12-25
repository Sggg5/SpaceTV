# HPP 1 video-source runtime

This subtree vendors the core of https://github.com/bellard/quickjs (VERSION 2026-06-04, MIT).
The APK includes the license in assets/QuickJS-LICENSE.txt. No libc module, filesystem or external module loader is registered.
The Android build packages the arm64 library from jniLibs. Rebuild it after editing the native code:

```powershell
$nd = "$env:LOCALAPPDATA/Android/Sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/windows-x86_64/bin"
& "$nd/clang.exe" --target=aarch64-linux-android35 -D_GNU_SOURCE '-DCONFIG_VERSION=\"2026-06-04\"' -O2 -fPIC -shared -fvisibility=hidden '-Wl,-z,max-page-size=16384' '-Wl,-Bsymbolic' -o ../../jniLibs/arm64-v8a/libhppjs.so hpp.c quickjs.c dtoa.c libregexp.c libunicode.c cutils.c -lm
```

PowerShell 5.1 strips plain `-DCONFIG_VERSION="2026-06-04"` quotes and quickjs.c then fails to compile; the escaped form above works, as does the same command from Git Bash.

Import only trusted plugins. Each call gets a new in-process JS runtime, not a separate OS process. Only the HTTP and text-setting subset in HppJs.kt is implemented.

## Budgets (per call unless noted)

| Limit | Value | Where |
| --- | --- | --- |
| Whole-script time | 60 s (2 s for `meta`, 20 s for the 推荐 shelf preview) | `HppJs.call`, `HppWorkbench.kt`, `hpp.c` |
| Single HTTP request | 20 s; media playback client has no whole-call timeout | `HppJs.kt` (`api` vs `http`) |
| HTTP requests | 64 | `HppHost.kt` |
| Parsed HTML | 8 MiB | `HppHost.kt` |
| DOM handles | 24 000 | `HppHost.kt` |
| Response body | 2 MiB | `HppJs.kt` |
| Bridge calls (HTTP + DOM + codec) | 2 000 000 | `hpp.c` |

Bundled HGhub home pages need 10-30 requests and some pages are slow; the older 12-request / 18 s / 8192-bridge budget made most of them fail even when the site was reachable.

Forwarded request headers: `accept`, `accept-language`, `authorization`, `cache-control`, `content-type`, `cookie`, `origin`, `pragma`, `range`, `referer`, `user-agent`, `x-app-name`, `x-app-version`, `x-requested-with`, `x-time-zone`. Responses include `setCookies` (all `Set-Cookie` lines) next to the collapsed `headers` map.
