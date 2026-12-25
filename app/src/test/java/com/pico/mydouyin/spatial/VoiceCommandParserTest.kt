package com.pico.mydouyin.spatial.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandParserTest {
    @Test fun parsesPlaybackAndSeekCommands() {
        assertEquals(VoiceCommand.Pause, VoiceCommandParser.parse("暂停"))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("继续播放"))
        assertEquals(VoiceCommand.Next, VoiceCommandParser.parse("下一集"))
        assertEquals(VoiceCommand.Previous, VoiceCommandParser.parse("上一条"))
        assertEquals(VoiceCommand.SeekBy(30_000L), VoiceCommandParser.parse("快进30秒"))
        assertEquals(VoiceCommand.SeekBy(-120_000L), VoiceCommandParser.parse("快退2分钟"))
        assertEquals(VoiceCommand.SeekBy(15_000L), VoiceCommandParser.parse("fast forward"))
    }

    @Test fun parsesSpatialCommands() {
        assertEquals(VoiceCommand.Set3D(true), VoiceCommandParser.parse("打开3D"))
        assertEquals(VoiceCommand.Set3D(false), VoiceCommandParser.parse("关掉3D"))
        assertEquals(VoiceCommand.SetPassthrough(true), VoiceCommandParser.parse("开启透视"))
        assertEquals(VoiceCommand.SetPassthrough(false), VoiceCommandParser.parse("关闭透视"))
        assertEquals(VoiceCommand.ScaleScreen(25), VoiceCommandParser.parse("大一点"))
        assertEquals(VoiceCommand.ScaleScreen(-25), VoiceCommandParser.parse("缩小"))
        assertEquals(VoiceCommand.Recenter, VoiceCommandParser.parse("重置视角"))
        assertEquals(VoiceCommand.Exit, VoiceCommandParser.parse("退出"))
        assertNull(VoiceCommandParser.parse("今天天气不错"))
    }
}
