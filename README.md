# SpaceTV（空间TV）

面向 **PICO Spatial OS（Spatial SDK 6.3.4）** 的原生空间影音播放器。

## 主要功能

- **多源聚合与在线播放**：基于 Go 原生核心（`libmydouyin_core.so`）支持短视频、影视、TVBox、聚合直播、搜索、历史记录与扫码登录；支持 HPP 1 视频源插件（含 `GET / HEAD / POST` 请求）。
- **本地与局域网片源**：支持 **SMB 2/3**（自动发现、同目录 `thumb / fanart / poster` 封面与视频抓帧回退）、**DLNA**、**夸克网盘** 与 **资料库 / JavMasterBridge**。
- **氛围影院与沉浸观影**：
  - 360° 椭圆高斯氛围光晕（4 种强度与 4 种风格）+ 字幕安全柔化圆角；
  - 支持 VR180 / 360° / 鱼眼 / 曲面 / 平面投影与 **2D 转 3D**（PICO 原生立体转换 / AI 深度转换，连续播放自动继承开关）；
  - 手柄交互：按住食指扳机 260ms 防误触后可拖动视角与扭转手腕倾斜（Roll），搭配摇杆缩放/平移/转向；B 键分层返回（沉浸回退、主窗口双击退出）。
- **画质增强与补帧**：内置 `CAS`、`SGSR 1`、`Anime4K` 实时 OpenGL ES 超分，以及 `QuickSRNetSmall` AI 超分与 `RIFE v4.6` Vulkan AI 补帧（可选）。
- **离线字幕与翻译**：内置 `SenseVoice`（ONNX，Git LFS 管理）实时语音识别与离线 `MarianMT` 翻译支持。
- **夜间模式**：右上角一键切换深色毛玻璃主题，全窗口同步生效并持久化保存。

## 工程结构

```text
.
├── app/                      # 单一 Android Application 模块 (com.pico.mydouyin.spatial)
│   ├── libs/                 # sherpa-onnx、jcifs、jsoup、bouncycastle、slf4j
│   └── src/main/
│       ├── assets/           # 许可声明与内置模型 (ONNX 通过 Git LFS 管理)
│       ├── jniLibs/          # arm64-v8a 原生库
│       └── java/             # Kotlin + PICO Spatial UI + Media3 播放器代码
├── gradle/                   # Gradle Wrapper 与版本目录 (libs.versions.toml)
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

## 本地构建

- **JDK**：Java 21
- **Android SDK**：`compileSdk = 35`，`minSdk = 35`，`targetSdk = 35`（`arm64-v8a`）
- **Git LFS**：克隆仓库后请先拉取 LFS 大文件（`git lfs pull`）

```bash
./gradlew :app:assembleDebug
```

输出 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 本地视频与 NAS

- 在「资源库 → 本地 → 文件夹浏览」授权所有文件访问后，可直接浏览头显内部存储中的目录和视频，无需等待媒体库索引。部分系统保护目录仍可能无法访问；也可切换到「媒体库」浏览已索引的视频。
- 在「资源库 → SMB」输入 NAS 的 `IP/共享名`，并填写 NAS 用户名和密码；访客共享可将账号留空。密码只在本次应用运行期间保留，重启后需要重新输入。自动发现依赖局域网服务广播，未发现时仍可手动输入地址。
- 当前账号登录实现尚需在不同 NAS 上验证兼容性；若连接失败，请检查网络、共享名、SMB 2/3 及账号对共享的访问权限。

HGhub 默认提供 HGhub-Plugin 在线清单。在「TVBox / HGhub → HGhub → 管理与导入」中查看内置清单、预览并确认导入所需插件。清单需要网络连接；已有自定义订阅不会被覆盖，插件也不会被自动安装。

TVBox 的订阅管理中提供内置线路清单，加载后可选择线路加入已有订阅；线路由第三方维护，是否可用取决于网络及各线路本身。

## VibeLab 提交规范说明

- 本仓库为单应用独立 Android Gradle 工程，根目录即工程根目录，保留完整 `gradle/` 目录。
- 不包含 `local.properties`、签名密钥（`*.jks` / `*.keystore`）、构建产物（`*.apk` / `*.aab`）或私有凭证。
- `gradle.properties` 未指定 `org.gradle.java.home`，`build.gradle.kts` 未配置 release 签名。
- 如需通过 PICO VibeLab 提交，请参考 [PICO VibeLab 提交要求](https://developer-cn.picoxr.com/document/distribute/pico-vibelab-requirements/) 并使用 `pico-release` 生成/提交 `vibelab.yaml`。

## 致谢

- 本项目上游核心与接口协议参考 [margbug01/MyDouyin](https://github.com/margbug01/MyDouyin)。
- 所用开源组件许可声明见 `app/src/main/assets/` 下各 LICENSE 文件。
