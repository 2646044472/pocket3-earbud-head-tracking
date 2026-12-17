package dev.headbridge.pocket

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class AppTextTest {
    @Test fun languageChangeUpdatesBothProfilesAndCueSequence() {
        assertFalse(words.english)
        assertEquals("随望", words.appName)
        assertEquals("自然", Response.NORMAL.caption)
        assertEquals("向右转头", X3Check.prompts[1])
        val duration = X3Check.total
        try {
            chooseEnglish(true)
            assertEquals("SuiWang", words.appName)
            assertEquals("Natural", Response.NORMAL.caption)
            assertEquals("Turn right", X3Check.prompts[1])
            assertEquals("Step 2 of 7", words.progress(2, 7))
            assertEquals(duration, X3Check.total)
            assertEquals(7, X3Check.prompts.size)
            assertEquals(X3Check.prompts.size, X3Check.short.size)
            assertEquals("A 20° turn sets a 15° pan target", String.format(Locale.ROOT, words.gainHint, 15))
        } finally {
            chooseEnglish(false)
        }
        assertEquals("向右转头", X3Check.prompts[1])
        assertEquals("自然", Response.NORMAL.caption)
        assertEquals("转头 20°，镜头目标约 15°", String.format(Locale.ROOT, words.gainHint, 15))
    }

    @Test fun reportsStayOnTheAllowlistInBothLanguages() {
        try {
            for (english in listOf(false, true)) {
                chooseEnglish(english)
                val report = CameraReport(200 * MS)
                report.stage(words.waitingPair, 260 * MS)
                report.stage("unexpected-device-identifier", 280 * MS)
                report.stage(words.waitingPair, 380 * MS)
                val summary = report.summary(420 * MS)
                assertTrue(summary.contains(words.cameraSession))
                assertEquals(1, summary.split(words.bluetoothReady).size - 1)
                assertFalse(summary.contains("unexpected-device-identifier"))
                assertEquals(english, summary.none { it in '\u4e00'..'\u9fff' })
                val run = X3Run()
                assertTrue(run.start(10, 20))
                assertEquals(words.checkingX3, run.note)
                assertTrue(run.next("prime", 200))
                assertTrue(run.next("prove", 500))
                assertFalse(run.next("live", 600, false))
                assertTrue(run.next("live", 610, true))
            }
        } finally {
            chooseEnglish(false)
        }
    }
}
