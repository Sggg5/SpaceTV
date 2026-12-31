package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.pico.mydouyin.spatial.util.LanQuickPush
import com.pico.mydouyin.spatial.util.QrCodeGenerator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.platform.LaunchActivity
import com.pico.mydouyin.spatial.player.CaptionMode
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsWorkbench(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val captions = SpatialAppStore.playbackEngine.captions
    var testStatus by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val projPrefs = remember(context) { context.getSharedPreferences("projection", Context.MODE_PRIVATE) }
    val handEye = remember(context) { HandEyeState(context) }

    val permTick = LaunchActivity.handEyePermissionResult.intValue
    LaunchedEffect(permTick) {
        handEye.refreshPermissions(context)
    }
    LaunchedEffect(handEye) {
        handEye.requestPermissionsAction = {
            val missing = buildList<String> {
                if (!handEye.handGranted) add(PERM_HAND_TRACKING)
                if (!handEye.eyeGranted) add(PERM_EYE_TRACKING)
            }
            if (missing.isNotEmpty()) {
                val ok = LaunchActivity.requestHandEye(missing.toTypedArray())
                if (!ok) SpatialAppStore.showToast("请在系统设置中授权手势/眼动权限")
            }
        }
    }

    var autoImmersive by remember { mutableStateOf(projPrefs.getBoolean("autoImmersive", true)) }
    var convert3d by remember { mutableStateOf(projPrefs.getBoolean("convert3d", false)) }
    var glow by remember { mutableFloatStateOf(projPrefs.getFloat("glow", 0.85f)) }
    var glowStyle by remember { mutableIntStateOf(projPrefs.getInt("glowStyle", 0).coerceIn(0, 4)) }

    var keyInput by remember(captions.deepseekApiKey) { mutableStateOf(captions.deepseekApiKey) }
    var modelInput by remember(captions.deepseekModel) { mutableStateOf(captions.deepseekModel) }
    var urlInput by remember(captions.deepseekBaseUrl) { mutableStateOf(captions.deepseekBaseUrl) }

    val dark = SpatialAppStore.nightMode
    val pageBg = if (dark) Color(0xAA0F131C) else Color(0xB8E6EAF0)
    val inkPrimary = if (dark) Color(0xFFF5F7FB) else Color(0xFF11151E)
    val inkMuted = if (dark) Color(0xFFC2CBD9) else Color(0xFF3E4756)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg, RoundedCornerShape(20.dp))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("设置", style = PicoTheme.typography.headlineSmall, color = inkPrimary)
                Text("字幕翻译、DeepSeek API、手势眼动与显示偏好", style = PicoTheme.typography.bodySmall, color = inkMuted)
            }
            SourceChoice("返回", true, onClose)
        }

        // 0. LAN Phone Quick-Push QR Card
        val pushUrl = LanQuickPush.url
        val pushQr = remember(pushUrl) { if (pushUrl.isNotBlank()) QrCodeGenerator.generate(pushUrl, 360) else null }
        SettingsSectionCard(
            title = "手机扫码快传（推荐）",
            subtitle = "同一 Wi-Fi 下手机扫码一次搞定：抖音/B站登录跳转、TVBox/HGhub 订阅源、DeepSeek 密钥与剪贴板。",
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceChoice(
                    label = if (pushUrl.isBlank()) "开启快传二维码" else "刷新二维码",
                    active = pushUrl.isBlank(),
                ) {
                    if (pushUrl.isNotBlank()) LanQuickPush.stop()
                    LanQuickPush.start(context)
                }
                if (pushUrl.isNotBlank()) {
                    SourceChoice("关闭快传") { LanQuickPush.stop() }
                }
            }
            if (pushQr != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        bitmap = pushQr,
                        contentDescription = "手机快传二维码",
                        modifier = Modifier
                            .size(180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(6.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(LanQuickPush.status.ifBlank { "同一 Wi-Fi 下扫码即可推送" }, color = GlassInk)
                        Text(pushUrl, style = PicoTheme.typography.bodySmall, color = GlassSecondary)
                    }
                }
            }
        }

        // 1. DeepSeek API Translation
        SettingsSectionCard(
            title = "DeepSeek API 翻译",
            subtitle = "密钥仅保存于本机 SharedPreferences，不会上传至仓库；失败自动回退离线模型 / MyMemory。",
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChoice(
                    label = when {
                        !captions.deepseekConfigured -> "未配置密钥"
                        captions.deepseekEnabled -> "DeepSeek · 已启用"
                        else -> "DeepSeek · 已停用"
                    },
                    active = captions.deepseekEnabled && captions.deepseekConfigured,
                ) {
                    if (captions.deepseekConfigured) {
                        captions.toggleDeepSeek(!captions.deepseekEnabled)
                    } else {
                        SpatialAppStore.showToast("请先输入并保存 DeepSeek API Key")
                    }
                }
                SourceChoice(
                    label = if (captions.contextAware) "多轮上下文 · 开" else "多轮上下文 · 关",
                    active = captions.contextAware,
                ) { captions.updateContextAware(!captions.contextAware) }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    TextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text("输入 DeepSeek API Key（sk-...）", color = GlassSecondary) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SourceChoice("粘贴密钥") {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                    if (pasted.isNotEmpty()) {
                        keyInput = pasted
                        SpatialAppStore.showToast("已从剪贴板粘贴密钥")
                    } else {
                        SpatialAppStore.showToast("剪贴板为空")
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    TextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        singleLine = true,
                        placeholder = { Text("模型名（默认 deepseek-chat）", color = GlassSecondary) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(Modifier.weight(1.6f)) {
                    TextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        placeholder = { Text("接口地址（默认官方 chat/completions）", color = GlassSecondary) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceChoice("保存并启用", true) {
                    captions.updateDeepSeekConfig(
                        apiKey = keyInput,
                        baseUrl = urlInput,
                        model = modelInput,
                        enabled = true,
                    )
                    SpatialAppStore.showToast(
                        if (keyInput.isNotBlank()) "已保存并启用 DeepSeek 翻译" else "请填写有效的 API Key",
                    )
                }
                SourceChoice(if (testing) "测试中..." else "测试连接") {
                    if (!testing) {
                        testing = true
                        testStatus = "正在测试连接..."
                        scope.launch {
                            val res = captions.testDeepSeekConnection(
                                apiKey = keyInput,
                                baseUrl = urlInput,
                                model = modelInput,
                            )
                            testing = false
                            testStatus = res.fold(
                                onSuccess = { it },
                                onFailure = { "连接失败：${it.message ?: it.javaClass.simpleName}" },
                            )
                        }
                    }
                }
                if (captions.deepseekConfigured) {
                    SourceChoice("清除密钥") {
                        keyInput = ""
                        testStatus = ""
                        captions.clearDeepSeekKey()
                        SpatialAppStore.showToast("已清除 DeepSeek 密钥")
                    }
                }
            }
            if (testStatus.isNotEmpty()) {
                Text(
                    text = testStatus,
                    style = PicoTheme.typography.bodySmall,
                    color = if (testStatus.startsWith("连接成功")) Color(0xFF4ADE80) else GlassSecondary,
                )
            }
        }

        // 2. AI Subtitles & Speech
        SettingsSectionCard(
            title = "字幕与 AI 听译",
            subtitle = "优先顺序：DeepSeek（若启用）→ 本机离线 MarianMT → MyMemory",
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CaptionMode.entries.forEach { mode ->
                    SourceChoice(mode.label, captions.mode == mode) {
                        captions.select(mode)
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChoice(if (captions.japaneseSpeech) "原声 · 日语" else "原声 · 自动", captions.japaneseSpeech) {
                    captions.languages(speech = !captions.japaneseSpeech)
                }
                SourceChoice(if (captions.japaneseTarget) "译成 · 日文" else "译成 · 中文", captions.japaneseTarget) {
                    captions.languages(target = !captions.japaneseTarget)
                }
                SourceChoice(if (captions.speakEnabled) "语音朗读 · 开" else "语音朗读 · 关", captions.speakEnabled) {
                    captions.updateSpeakEnabled(!captions.speakEnabled)
                }
                if (captions.speakEnabled) {
                    SourceChoice("语速 · ${captions.speakSpeed}x") { captions.cycleSpeakSpeed() }
                    SourceChoice("音色 · ${captions.speakVoiceLabel}") { captions.cycleSpeakVoice() }
                    SourceChoice(
                        if (captions.duckVideoAudio) "原声压低 · 开" else "原声压低 · 关",
                        captions.duckVideoAudio,
                    ) { captions.updateDuckVideoAudio(!captions.duckVideoAudio) }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChoice("无背景", captions.backgroundIndex == 0) {
                    captions.appearance(background = if (captions.backgroundIndex == 0) 2 else 0)
                }
                SourceChoice(listOf("底色", "浅背景", "半透背景", "黑背景")[captions.backgroundIndex]) {
                    captions.appearance(background = captions.backgroundIndex % 3 + 1)
                }
                SourceChoice("字号 · " + listOf("小", "中", "大", "特大")[captions.sizeIndex]) {
                    captions.appearance(size = (captions.sizeIndex + 1) % 4)
                }
                SourceChoice("位置 · " + listOf("上", "中", "下")[captions.positionIndex]) {
                    captions.appearance(position = (captions.positionIndex + 1) % 3)
                }
                SourceChoice("恢复默认") { captions.appearance(1, 2, 2) }
            }
        }

        // 3. Hand Gesture & Eye Tracking
        SettingsSectionCard(
            title = "手势与眼动交互",
            subtitle = "原始手部与眼动数据仅在沉浸模式（Full Space）下生效；2D 窗口默认支持系统原生眼动+捏合。",
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChoice(
                    label = if (handEye.handEnabled) "手势控制 · 开" else "手势控制 · 关",
                    active = handEye.handEnabled && handEye.handGranted,
                ) { handEye.setHand(!handEye.handEnabled, context) }
                SourceChoice(
                    label = if (handEye.eyeEnabled) "眼动唤醒 · 开" else "眼动唤醒 · 关",
                    active = handEye.eyeEnabled && handEye.eyeGranted,
                ) { handEye.setEye(!handEye.eyeEnabled, context) }
                if (!handEye.handGranted || !handEye.eyeGranted) {
                    SourceChoice("授权手势/眼动权限", true) { handEye.requestPermissions() }
                } else {
                    SourceChoice("权限已授权", true) {}
                }
            }
            Text(
                text = "隐藏控制栏时：轻捏播放/暂停 · 捏住左右拖快进/快退 · 捏住上下拖调音量 · 张开手掌开关控制栏 · 眼动看底部自动唤醒",
                style = PicoTheme.typography.bodySmall,
                color = GlassSecondary,
            )
        }

        // 4. Display & Playback
        SettingsSectionCard(
            title = "显示与播放",
            subtitle = "外观主题、沉浸影院环境光晕及默认 3D 策略（8K / VR180 自动禁用转 3D）。",
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChoice(
                    label = if (SpatialAppStore.nightMode) "夜间模式 · 开" else "日间模式 · 开",
                    active = SpatialAppStore.nightMode,
                ) { SpatialAppStore.toggleNightMode() }
                SourceChoice(
                    label = if (autoImmersive) "自动沉浸 · 开" else "自动沉浸 · 关",
                    active = autoImmersive,
                ) {
                    autoImmersive = !autoImmersive
                    projPrefs.edit().putBoolean("autoImmersive", autoImmersive).apply()
                }
                SourceChoice(
                    label = if (convert3d) "默认转 3D · 开" else "默认转 3D · 关",
                    active = convert3d,
                ) {
                    convert3d = !convert3d
                    projPrefs.edit().putBoolean("convert3d", convert3d).apply()
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("光晕", color = GlassInk, modifier = Modifier.align(Alignment.CenterVertically))
                listOf("柔和" to 0.52f, "标准" to 0.85f, "浓郁" to 1.15f, "沉浸" to 1.45f).forEach { (label, level) ->
                    SourceChoice(label, glow == level) {
                        glow = level
                        projPrefs.edit().putFloat("glow", level).apply()
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("风格", color = GlassInk, modifier = Modifier.align(Alignment.CenterVertically))
                listOf("扩散" to 0, "极光" to 1, "聚焦" to 2, "霓虹" to 3, "拾色" to 4).forEach { (label, style) ->
                    SourceChoice(label, glowStyle == style) {
                        glowStyle = style
                        projPrefs.edit().putInt("glowStyle", style).apply()
                    }
                }
            }
        }

        // 5. Diagnostics & Cache
        val offlineRoot = remember(context) { com.pico.mydouyin.spatial.player.OfflineTranslator.defaultRoot(context) }
        val offlineMt = remember(offlineRoot) { com.pico.mydouyin.spatial.player.OfflineTranslator(offlineRoot) }
        val rvmReady = remember(context) { com.pico.mydouyin.spatial.player.RvmMatting.isAvailable(context) }
        val jaMtReady = remember(offlineMt) { offlineMt.hasModel("ja-zh") }
        val enMtReady = remember(offlineMt) { offlineMt.hasModel("en-zh") }
        var cacheNote by remember { mutableStateOf("") }
        SettingsSectionCard(
            title = "诊断与缓存",
            subtitle = "版本 ${com.pico.mydouyin.spatial.BuildConfig.VERSION_NAME} · 快速检查本地组件就绪状态。",
        ) {
            val coreLabel = when (SpatialAppStore.coreState) {
                is com.pico.mydouyin.spatial.state.CoreState.Ready -> "就绪"
                is com.pico.mydouyin.spatial.state.CoreState.Booting -> "启动中"
                is com.pico.mydouyin.spatial.state.CoreState.Error -> "异常"
            }
            Text(
                text = "核心服务：$coreLabel  ·  RVM 512 抠像：${if (rvmReady) "就绪" else "未就绪"}  ·  离线翻译：日→中 ${if (jaMtReady) "✓" else "✗"} / 英→中 ${if (enMtReady) "✓" else "✗"}",
                style = PicoTheme.typography.bodySmall,
                color = GlassInk,
            )
            Text(
                text = "手势权限：${if (handEye.handGranted) "已授权" else "未授权"}  ·  眼动权限：${if (handEye.eyeGranted) "已授权" else "未授权"}  ·  DeepSeek：${if (captions.deepseekEnabled && captions.deepseekConfigured) "已启用" else if (captions.deepseekConfigured) "已配置未启用" else "未配置"}",
                style = PicoTheme.typography.bodySmall,
                color = GlassSecondary,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceChoice("清理图片与临时缓存") {
                    val freed = runCatching {
                        val dir = context.cacheDir
                        val before = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
                        val after = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        ((before - after).coerceAtLeast(0L) / 1024L / 1024f)
                    }.getOrDefault(0f)
                    cacheNote = "已释放约 %.1f MB 缓存".format(freed)
                    SpatialAppStore.showToast(cacheNote)
                }
                if (cacheNote.isNotEmpty()) {
                    Text(cacheNote, style = PicoTheme.typography.bodySmall, color = GlassSecondary)
                }
            }
        }

        Spacer(Modifier.height(72.dp))
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    val dark = SpatialAppStore.nightMode
    val cardBg = if (dark) Color(0xDC1B202C) else Color(0xF0F4F6FA)
    val cardBorder = if (dark) Color(0x33FFFFFF) else Color(0x2214171F)
    val titleColor = if (dark) Color(0xFFF5F7FB) else Color(0xFF11151E)
    val subColor = if (dark) Color(0xFFC2CBD9) else Color(0xFF3E4756)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardBg)
            .border(1.dp, cardBorder, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = PicoTheme.typography.titleMedium, color = titleColor)
            Text(subtitle, style = PicoTheme.typography.bodySmall, color = subColor)
        }
        content()
    }
}
