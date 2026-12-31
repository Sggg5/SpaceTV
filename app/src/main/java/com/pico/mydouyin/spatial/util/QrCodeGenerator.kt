package com.pico.mydouyin.spatial.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface

object QrCodeGenerator {
    fun generate(content: String, sizePx: Int = 420): ImageBitmap? {
        if (content.isBlank()) return null
        // Hongguo (and some providers) return a pre-rendered QR code as a data:image/...;base64,... URI.
        if (content.startsWith("data:image/", ignoreCase = true)) {
            val comma = content.indexOf(',')
            if (comma > 0 && content.substring(0, comma).contains("base64", ignoreCase = true)) {
                return runCatching {
                    val bytes = Base64.decode(content.substring(comma + 1), Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
        return runCatching {
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val rowOffset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[rowOffset + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
                }
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.getOrNull()
    }

    /**
     * Replaces loopback host in [remoteWebUrl] with the device's LAN IPv4 address if available,
     * so a phone on the same Wi-Fi can scan and open the `/remote` helper directly.
     */
    fun resolveLanUrl(remoteWebUrl: String): String {
        if (remoteWebUrl.isBlank()) return ""
        val lanIp = localLanIpv4() ?: return remoteWebUrl
        return remoteWebUrl
            .replace("://127.0.0.1", "://$lanIp")
            .replace("://localhost", "://$lanIp")
            .replace("://0.0.0.0", "://$lanIp")
    }

    fun localLanIpv4(): String? = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement()
            if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    return@runCatching addr.hostAddress
                }
            }
        }
        null
    }.getOrNull()
}
