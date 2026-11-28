package ua.touchbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.touchbridge.core.Act
import ua.touchbridge.pad.Cmd
import ua.touchbridge.pad.HidKeymap
import ua.touchbridge.pad.VoiceCommands
import ua.touchbridge.screen.AppCatalog
import ua.touchbridge.ui.IconSet
import ua.touchbridge.ui.Seg
import ua.touchbridge.ui.SvgPath

class MiscTest {
    private fun act(s: String): Act? = (VoiceCommands.parse(s) as? Cmd.Do)?.act

    @Test fun voiceCommands() {
        assertEquals(Act.BACK, act("Назад"))
        assertEquals(Act.VOL_UP, act("громче"))
        assertEquals(Act.SWIPE_UP, act("Следующее видео"))
        assertEquals(Act.HOME, act("додому"))
        assertEquals(Act.MUTE, act("выключи звук"))
        assertEquals(Act.FORWARD, act("вперёд"))
        val rep = VoiceCommands.parse("громче три раза") as Cmd.Do
        assertEquals(3, rep.times)
        val rep2 = VoiceCommands.parse("тише тише") as Cmd.Do
        assertEquals(Act.VOL_DOWN, rep2.act); assertEquals(2, rep2.times)
        val open = VoiceCommands.parse("Открой TikTok") as Cmd.Open
        assertEquals("tiktok", open.app)
        val type = VoiceCommands.parse("напиши Привет, как дела?") as Cmd.Type
        assertEquals("Привет, как дела?", type.text)
        assertNull(VoiceCommands.parse("какая сегодня погода"))
    }

    @Test fun appNameMatching() {
        assertEquals(AppCatalog.norm("TikTok"), AppCatalog.norm("тикток"))
        assertEquals(AppCatalog.norm("Telegram"), AppCatalog.norm("телеграм"))
        assertTrue(AppCatalog.norm("YouTube").contains(AppCatalog.norm("ютуб")))
        assertTrue(AppCatalog.distance(AppCatalog.norm("Viber"), AppCatalog.norm("вайбер")) <= 1)
    }

    @Test fun hidKeys() {
        assertEquals(0x04, HidKeymap.key('a', "en")!!.code)
        assertEquals(HidKeymap.SHIFT, HidKeymap.key('A', "en")!!.mod)
        assertEquals(0x14, HidKeymap.key('й', "ru")!!.code) // q
        assertEquals(0x16, HidKeymap.key('і', "uk")!!.code) // s
        assertEquals(0x38, HidKeymap.key('.', "ru")!!.code)
        assertEquals(HidKeymap.SPACE, HidKeymap.key(' ', "ru")!!.code)
        assertNotNull(HidKeymap.key('Ж', "ru"))
    }

    @Test fun allIconsParse() {
        for ((name, spec) in IconSet.all) {
            for (layer in spec.split('|')) {
                val segs = SvgPath.parse(layer.substring(2))
                assertTrue("icon $name is empty", segs.isNotEmpty())
                assertTrue("icon $name starts without move", segs.first() is Seg.Move)
            }
        }
    }

    @Test fun arcBecomesCurves() {
        val segs = SvgPath.parse("M0,0 A10,10 0 0 1 20,0")
        assertTrue(segs.drop(1).all { it is Seg.Cubic })
        val last = segs.last() as Seg.Cubic
        assertEquals(20f, last.x, 0.001f)
        assertEquals(0f, last.y, 0.001f)
    }
}
