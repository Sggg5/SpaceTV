package dev.margbug.mydouyin.tv.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

sealed interface CoreEvent {
    @Serializable data class RemoteSearch(val query: String, val mode: String = "all") : CoreEvent
    @Serializable data class RemoteOpen(val source: Mode, val id: String, val url: String = "") : CoreEvent
    @Serializable data class SourceAdded(val kind: String = "", val name: String = "") : CoreEvent
    @Serializable data class ProxyUpdated(val proxyUrl: String = "") : CoreEvent
    @Serializable data class RemoteKeyPressed(val key: String) : CoreEvent
    @Serializable data class Handoff(val card: MediaCard, val positionSec: Int = 0, val episode: Int = 0) : CoreEvent
    @Serializable data class CompanionChanged(val paired: Boolean = false, val online: Boolean = false, val peerName: String = "") : CoreEvent
    @Serializable data class AuthUpdated(val mode: Mode, val signedIn: Boolean = false, val account: String = "") : CoreEvent
    @Serializable data class Toast(val message: String, val level: ToastLevel = ToastLevel.INFO) : CoreEvent
    data class Unknown(val type: String) : CoreEvent

    companion object {
        fun parse(text: String): CoreEvent {
            val frame = runCatching { CoreJson.decodeFromString(EventFrame.serializer(), text) }
                .getOrElse { return Unknown("malformed") }
            val p = frame.payload
            return runCatching {
                when (frame.type) {
                    "remote.search" -> CoreJson.decodeFromJsonElement<RemoteSearch>(p)
                    "remote.open" -> CoreJson.decodeFromJsonElement<RemoteOpen>(p)
                    "remote.source_added" -> CoreJson.decodeFromJsonElement<SourceAdded>(p)
                    "remote.proxy_updated" -> CoreJson.decodeFromJsonElement<ProxyUpdated>(p)
                    "remote.key" -> CoreJson.decodeFromJsonElement<RemoteKeyPressed>(p)
                    "companion.handoff" -> CoreJson.decodeFromJsonElement<Handoff>(p)
                    "companion.status" -> CoreJson.decodeFromJsonElement<CompanionChanged>(p)
                    "auth.updated" -> CoreJson.decodeFromJsonElement<AuthUpdated>(p)
                    "toast" -> CoreJson.decodeFromJsonElement<Toast>(p)
                    else -> Unknown(frame.type)
                }
            }.getOrElse { Unknown(frame.type) }
        }
    }
}

@Serializable
enum class ToastLevel {
    @SerialName("info") INFO,
    @SerialName("warn") WARN,
    @SerialName("error") ERROR,
}

@Serializable
private data class EventFrame(val type: String, val payload: JsonObject = JsonObject(emptyMap()))
