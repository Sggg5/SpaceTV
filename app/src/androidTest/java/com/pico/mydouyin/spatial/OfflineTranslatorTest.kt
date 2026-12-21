package com.pico.mydouyin.spatial

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.player.OfflineTranslator
import kotlinx.coroutines.runBlocking
import org.junit.Test

class OfflineTranslatorTest {
    @Test fun translatesJapaneseAndEnglishOffline() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val mt = OfflineTranslator(OfflineTranslator.defaultRoot(ctx))
        try {
            check(mt.hasModel("ja-zh")) { "Missing ja-zh model in no_backup/mt/ja-zh" }
            check(mt.hasModel("en-zh")) { "Missing en-zh model in no_backup/mt/en-zh" }

            val jaSamples = listOf(
                "ありがとうございます",
                "おはようございます",
                "無理しないでね",
            )
            for (s in jaSamples) {
                val t0 = SystemClock.elapsedRealtime()
                val out = mt.translate(s, "ja-zh")
                val ms = SystemClock.elapsedRealtime() - t0
                Log.i("OfflineMTTest", "JA->ZH (${ms}ms): '$s' -> '$out'")
                check(!out.isNullOrBlank()) { "Empty JA->ZH output for: $s" }
            }

            val enSamples = listOf(
                "Hello, how are you today?",
                "This movie looks amazing in VR.",
            )
            for (s in enSamples) {
                val t0 = SystemClock.elapsedRealtime()
                val out = mt.translate(s, "en-zh")
                val ms = SystemClock.elapsedRealtime() - t0
                Log.i("OfflineMTTest", "EN->ZH (${ms}ms): '$s' -> '$out'")
                check(!out.isNullOrBlank()) { "Empty EN->ZH output for: $s" }
            }
        } finally {
            mt.close()
        }
    }
}
