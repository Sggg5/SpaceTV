package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.util.QrCodeGenerator
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import dev.margbug.mydouyin.tv.core.Mode

@Composable
fun AuthCompanionSection(modifier: Modifier = Modifier) {
    val authModes = remember { listOf(Mode.DOUYIN, Mode.BILI, Mode.HONGGUO) }
    val selectedMode = SpatialAppStore.authSelectedMode
    val authStatus = SpatialAppStore.authStatuses[selectedMode.id]
    val qrStart = SpatialAppStore.qrStart
    val qrPoll = SpatialAppStore.qrPoll
    val companionStatus = SpatialAppStore.companionStatus
    val endpoint = SpatialAppStore.endpoint

    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("43220") }
    var manualCode by remember { mutableStateOf("") }
    var companionExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Platform QR Login Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x26FFFFFF))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "平台账号登录（扫码授权）",
                style = PicoTheme.typography.titleMedium,
                color = GlassInk,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                authModes.forEach { mode ->
                    val status = SpatialAppStore.authStatuses[mode.id]
                    val isSelected = selectedMode == mode
                    val signedInLabel = if (status?.signedIn == true) " · 已登录" else ""
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) GlassActive else Color(0x33FFFFFF),
                            )
                            .spatialHoverEffect()
                            .clickable { SpatialAppStore.authSelectedMode = mode }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "${mode.fallbackLabel}$signedInLabel",
                            style = PicoTheme.typography.labelMedium,
                            color = GlassInk,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val accountText = if (authStatus?.signedIn == true) {
                    "已登录账号：${authStatus.account.ifBlank { "已授权" }}"
                } else {
                    "当前未登录 ${selectedMode.fallbackLabel}"
                }
                Text(
                    text = accountText,
                    style = PicoTheme.typography.bodyMedium,
                    color = GlassSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { SpatialAppStore.startQrLogin(selectedMode) },
                        size = ButtonDefaults.Small,
                    ) {
                        Text("生成登录二维码", color = GlassInk)
                    }
                    if (authStatus?.signedIn == true) {
                        Button(
                            onClick = { SpatialAppStore.logoutMode(selectedMode) },
                            size = ButtonDefaults.Small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x44FF4D4D),
                                contentColor = GlassInk,
                            ),
                        ) {
                            Text("退出", color = GlassInk)
                        }
                    }
                }
            }

            if (selectedMode == Mode.DOUYIN && authStatus?.signedIn != true) {
                Text(
                    text = "提示：若抖音扫码提示异常或一直无响应，推荐使用下方「手机扫码助手（/remote）」导入 Cookie，更稳定。",
                    style = PicoTheme.typography.bodySmall,
                    color = GlassSecondary,
                )
            }

            val qrContent = qrStart?.qrUrl.orEmpty().ifBlank { qrStart?.verificationUrl.orEmpty() }
            val qrBitmap = remember(qrContent) { QrCodeGenerator.generate(qrContent, 440) }
            if (qrBitmap != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        bitmap = qrBitmap,
                        contentDescription = "登录二维码",
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(8.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!qrStart?.userCode.isNullOrBlank()) {
                            Text(
                                text = "验证码：${qrStart?.userCode}",
                                style = PicoTheme.typography.titleSmall,
                                color = GlassInk,
                            )
                        }
                        Text(
                            text = SpatialAppStore.authMessage ?: "请打开手机 App 扫码确认",
                            style = PicoTheme.typography.bodySmall,
                            color = GlassSecondary,
                        )
                        val pollMsg = qrPoll?.message.orEmpty()
                        if (pollMsg.isNotBlank()) {
                            Text(
                                text = pollMsg,
                                style = PicoTheme.typography.bodySmall,
                                color = Color(0xFF006440),
                            )
                        }
                    }
                }
            } else if (!SpatialAppStore.authMessage.isNullOrBlank()) {
                Text(
                    text = SpatialAppStore.authMessage.orEmpty(),
                    style = PicoTheme.typography.bodySmall,
                    color = GlassSecondary,
                )
            }
        }

        // 2. Mobile /remote Helper Card
        val rawRemote = endpoint?.remoteWebUrl.orEmpty()
        val lanRemoteUrl = remember(rawRemote) { QrCodeGenerator.resolveLanUrl(rawRemote) }
        val remoteQr = remember(lanRemoteUrl) { QrCodeGenerator.generate(lanRemoteUrl, 320) }
        if (lanRemoteUrl.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x26FFFFFF))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (remoteQr != null) {
                    Image(
                        bitmap = remoteQr,
                        contentDescription = "手机扫码助手",
                        modifier = Modifier
                            .size(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(6.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "手机扫码助手（/remote）",
                        style = PicoTheme.typography.titleMedium,
                        color = GlassInk,
                    )
                    Text(
                        text = "同一 Wi-Fi 下用手机扫码，可快速导入 Cookie、添加 TVBox 订阅源或推送搜索/直开链接。",
                        style = PicoTheme.typography.bodySmall,
                        color = GlassSecondary,
                    )
                    Text(
                        text = lanRemoteUrl,
                        style = PicoTheme.typography.labelMedium,
                        color = Color(0xFF00569B),
                    )
                }
            }
        }

        // 3. LAN Companion Sync Card (collapsed by default)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x26FFFFFF))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { companionExpanded = !companionExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "客厅伴侣同步（桌面端 / NAS Docker）",
                        style = PicoTheme.typography.titleMedium,
                        color = GlassInk,
                    )
                    Text(
                        text = if (companionStatus?.paired == true) {
                            "已配对：${companionStatus.peerName.ifBlank { companionStatus.host }}（${if (companionStatus.online) "在线" else "离线"}）"
                        } else {
                            "可选高级功能：未使用电脑端 / NAS 版 MyDouyin 时可忽略"
                        },
                        style = PicoTheme.typography.bodySmall,
                        color = if (companionStatus?.paired == true) Color(0xFF8BE8C3) else GlassSecondary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { companionExpanded = !companionExpanded },
                        size = ButtonDefaults.Small,
                    ) {
                        Text(if (companionExpanded) "收起" else "展开", color = GlassInk)
                    }
                    if (companionExpanded) {
                        Button(
                            onClick = { SpatialAppStore.discoverCompanions() },
                            size = ButtonDefaults.Small,
                        ) {
                            Text(if (SpatialAppStore.companionLoading) "扫描中..." else "扫描局域网", color = GlassInk)
                        }
                        if (companionStatus?.paired == true) {
                            Button(
                                onClick = { SpatialAppStore.syncCompanionNow() },
                                size = ButtonDefaults.Small,
                            ) {
                                Text("立即同步", color = GlassInk)
                            }
                            Button(
                                onClick = { SpatialAppStore.unpairCompanion() },
                                size = ButtonDefaults.Small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0x44FF4D4D),
                                    contentColor = GlassInk,
                                ),
                            ) {
                                Text("解绑", color = GlassInk)
                            }
                        }
                    }
                }
            }

            if (companionExpanded) {
                if (companionStatus?.paired == true && companionStatus.lastSyncAt.isNotBlank()) {
                    Text(
                        text = "上次同步：${companionStatus.lastSyncAt}",
                        style = PicoTheme.typography.bodySmall,
                        color = GlassSecondary,
                    )
                }

                if (!SpatialAppStore.companionMessage.isNullOrBlank()) {
                    Text(
                        text = SpatialAppStore.companionMessage.orEmpty(),
                        style = PicoTheme.typography.bodySmall,
                        color = GlassSecondary,
                    )
                }

                SpatialAppStore.discoveredPeers.forEach { peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x22FFFFFF))
                            .spatialHoverEffect()
                            .clickable {
                                manualHost = peer.host
                                manualPort = peer.port.toString()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${peer.name.ifBlank { "MyDouyin Companion" }} (${peer.host}:${peer.port})",
                            style = PicoTheme.typography.bodySmall,
                            color = GlassInk,
                        )
                        Text(
                            text = "点击填入",
                            style = PicoTheme.typography.labelSmall,
                            color = Color(0xFF00569B),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1.4f)) {
                        TextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            placeholder = { Text("伴侣 IP (如 192.168.31.10)", color = GlassInk) },
                            singleLine = true,
                        )
                    }
                    Box(modifier = Modifier.weight(0.7f)) {
                        TextField(
                            value = manualPort,
                            onValueChange = { manualPort = it },
                            placeholder = { Text("43220", color = GlassInk) },
                            singleLine = true,
                        )
                    }
                    Box(modifier = Modifier.weight(0.9f)) {
                        TextField(
                            value = manualCode,
                            onValueChange = { manualCode = it },
                            placeholder = { Text("6位配对码", color = GlassInk) },
                            singleLine = true,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Button(
                        onClick = {
                            val port = manualPort.toIntOrNull() ?: 43220
                            if (manualHost.isNotBlank() && manualCode.isNotBlank()) {
                                SpatialAppStore.pairCompanion(manualHost, port, manualCode)
                            }
                        },
                        size = ButtonDefaults.Small,
                    ) {
                        Text("配对", color = GlassInk)
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}
