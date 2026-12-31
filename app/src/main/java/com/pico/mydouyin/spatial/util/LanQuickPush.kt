package com.pico.mydouyin.spatial.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pico.mydouyin.spatial.state.PrimaryTab
import com.pico.mydouyin.spatial.state.SpatialAppStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-dependency LAN-only quick-push server for sending:
 * 1) DeepSeek API Key + model name
 * 2) HGhub (HPP) HTTPS subscription URL
 * 3) Arbitrary text into the headset clipboard
 *
 * Protected by a per-session random token embedded in the QR URL.
 * Secrets are never logged.
 */
internal object LanQuickPush {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var appContext: Context? = null
    private var token: String = ""

    var url by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var pendingHppUrl by mutableStateOf<String?>(null)

    private fun generateToken(): String {
        val bytes = ByteArray(10)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun findLanIp(): String? {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            ifaces.asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    @Synchronized
    fun start(context: Context): String {
        appContext = context.applicationContext
        if (running.get() && url.isNotBlank()) return url
        val ip = findLanIp()
        if (ip.isNullOrBlank()) {
            status = "未检测到局域网 Wi-Fi IP"
            return ""
        }
        val socket = runCatching { ServerSocket(43225) }.getOrNull()
            ?: runCatching { ServerSocket(0) }.getOrNull()
        if (socket == null) {
            status = "启动快传服务失败"
            return ""
        }
        serverSocket = socket
        token = generateToken()
        url = "http://$ip:${socket.localPort}/push?t=$token"
        status = "同一 Wi-Fi 下用手机扫码即可推送"
        running.set(true)

        acceptThread = Thread({
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                Thread({ handleClient(client) }, "LanQuickPush-Client").apply { isDaemon = true; start() }
            }
        }, "LanQuickPush-Accept").apply { isDaemon = true; start() }

        return url
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        url = ""
        token = ""
        status = ""
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 8000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullPath = parts[1]
            val path = fullPath.substringBefore("?")
            val query = parseForm(fullPath.substringAfter("?", ""))

            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            if (query["t"] != token || token.isEmpty()) {
                writeHtml(s.getOutputStream(), 403, "<h3>链接无效或已过期，请重新扫描头显二维码。</h3>")
                return
            }

            if (method == "GET" && path == "/push") {
                writeHtml(s.getOutputStream(), 200, renderPage(""))
                return
            }

            if (method == "POST" && path == "/push") {
                val capped = contentLength.coerceIn(0, 32768)
                val bodyChars = CharArray(capped)
                var read = 0
                while (read < capped) {
                    val n = reader.read(bodyChars, read, capped - read)
                    if (n <= 0) break
                    read += n
                }
                val form = parseForm(String(bodyChars, 0, read))
                val action = form["action"].orEmpty()
                val message = handleAction(action, form)
                writeHtml(s.getOutputStream(), 200, renderPage(message))
                return
            }

            writeHtml(s.getOutputStream(), 404, "<h3>Not Found</h3>")
        }
    }

    private fun handleAction(action: String, form: Map<String, String>): String {
        val ctx = appContext ?: return "头显上下文未就绪"
        return when (action) {
            "deepseek" -> {
                val key = form["apiKey"]?.trim().orEmpty()
                val model = form["model"]?.trim().orEmpty().ifBlank { "deepseek-chat" }
                if (key.isBlank()) return "请填写 DeepSeek API Key"
                SpatialAppStore.playbackEngine.captions.updateDeepSeekConfig(
                    apiKey = key,
                    model = model,
                    enabled = true,
                )
                SpatialAppStore.showToast("手机已推送并启用 DeepSeek 配置")
                status = "已收到 DeepSeek 密钥（模型：$model）"
                "已发送到头显并保存启用 DeepSeek（模型：$model）"
            }
            "tvbox" -> {
                val name = form["name"]?.trim().orEmpty().ifBlank { "手机推送订阅" }
                val sub = form["url"]?.trim().orEmpty()
                if (!sub.startsWith("http://", ignoreCase = true) && !sub.startsWith("https://", ignoreCase = true)) {
                    return "TVBox 订阅地址必须以 http:// 或 https:// 开头"
                }
                SpatialAppStore.addTvboxSubscription(name, sub)
                SpatialAppStore.showToast("已接收 TVBox 订阅：$name")
                status = "已收到 TVBox 订阅：$name"
                "已发送到头显并提交添加 TVBox 订阅：$name"
            }
            "hghub" -> {
                val sub = form["url"]?.trim().orEmpty()
                if (!sub.startsWith("https://", ignoreCase = true)) {
                    return "HGhub 订阅地址必须以 https:// 开头"
                }
                pendingHppUrl = sub
                SpatialAppStore.selectPrimaryTab(PrimaryTab.TVBOX)
                SpatialAppStore.showToast("收到 HGhub 订阅地址，已放入导入框")
                status = "已收到 HGhub 订阅源地址"
                "已发送到头显，请在 HGhub「管理与导入」中预览确认导入"
            }
            "clipboard" -> {
                val text = form["text"]?.trim().orEmpty()
                if (text.isBlank()) return "内容为空"
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("SpaceTV", text))
                SpatialAppStore.showToast("手机已推送文字到头显剪贴板")
                status = "已写入头显剪贴板（${text.length} 字）"
                "已写入头显剪贴板（${text.length} 字）"
            }
            else -> "未知操作"
        }
    }

    private fun parseForm(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun writeHtml(out: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            403 -> "Forbidden"
            else -> "Not Found"
        }
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun renderPage(notice: String): String {
        val noticeHtml = if (notice.isNotBlank()) {
            "<div class='msg'>${escapeHtml(notice)}</div>"
        } else ""
        val remoteUrl = QrCodeGenerator.resolveLanUrl(SpatialAppStore.endpoint?.remoteWebUrl.orEmpty())
        val loginCardHtml = if (remoteUrl.isNotBlank()) {
            """
            <div class="card">
              <h3>账号登录（抖音 / B站 / 红果 Cookie）</h3>
              <p class="hint">抖音直接扫码易被风控，点下面一键进入头显内置 /remote 登录助手导入 Cookie，无需再扫第二个码。</p>
              <a class="btn" href="${escapeHtml(remoteUrl)}">打开账号登录助手（/remote）</a>
            </div>
            """.trimIndent()
        } else ""
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>空间TV 手机快传</title>
            <style>
              body{margin:0;padding:18px;font-family:-apple-system,BlinkMacSystemFont,sans-serif;background:#0f131c;color:#f3f5f8}
              h2{margin:0 0 14px;font-size:20px}
              .card{background:#1b2232;border-radius:14px;padding:14px;margin-bottom:14px;border:1px solid #2b354d}
              .card h3{margin:0 0 10px;font-size:15px}
              input,textarea{width:100%;box-sizing:border-box;padding:10px 12px;border-radius:10px;border:1px solid #35415c;background:#101522;color:#fff;font-size:14px;margin-bottom:8px}
              button,.btn{display:block;width:100%;box-sizing:border-box;text-align:center;text-decoration:none;padding:11px;border:0;border-radius:10px;background:#3b82f6;color:#fff;font-size:15px;font-weight:600}
              .msg{background:#123828;color:#7ef0be;padding:10px 12px;border-radius:10px;margin-bottom:14px;font-size:14px}
              .hint{font-size:12px;color:#98a4be;margin:0 0 8px}
            </style>
            </head>
            <body>
            <h2>空间TV · 手机快传</h2>
            $noticeHtml
            $loginCardHtml
            <div class="card">
              <h3>1. 推送 TVBox 订阅源</h3>
              <form method="post">
                <input type="hidden" name="action" value="tvbox">
                <input type="text" name="name" placeholder="订阅名称（可选）">
                <input type="url" name="url" placeholder="https:// 或 http:// 订阅地址" required>
                <button type="submit">添加到 TVBox</button>
              </form>
            </div>
            <div class="card">
              <h3>2. 推送 HGhub 订阅源地址</h3>
              <p class="hint">填写 HTTPS 清单地址，头显端收到后可预览确认导入。</p>
              <form method="post">
                <input type="hidden" name="action" value="hghub">
                <input type="url" name="url" placeholder="https://..." required>
                <button type="submit">发送到 HGhub</button>
              </form>
            </div>
            <div class="card">
              <h3>3. 推送 DeepSeek API Key</h3>
              <p class="hint">仅发送到你的头显本机保存，不会上传服务器。</p>
              <form method="post">
                <input type="hidden" name="action" value="deepseek">
                <input type="password" name="apiKey" placeholder="sk-..." required>
                <input type="text" name="model" value="deepseek-chat" placeholder="模型名（默认 deepseek-chat）">
                <button type="submit">保存并启用</button>
              </form>
            </div>
            <div class="card">
              <h3>4. 发送文字到头显剪贴板</h3>
              <form method="post">
                <input type="hidden" name="action" value="clipboard">
                <textarea name="text" rows="3" placeholder="粘贴任意链接或文本..." required></textarea>
                <button type="submit">写入头显剪贴板</button>
              </form>
            </div>
            </body>
            </html>
        """.trimIndent()
    }
}
