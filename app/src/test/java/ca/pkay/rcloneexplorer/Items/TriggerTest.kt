package ca.pkay.rcloneexplorer.Items

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TriggerTest {

    @Test
    fun jsonRoundTrip_preservesAllFieldsIncludingWeekdays() {
        val original = Trigger(42L).apply {
            title = "Nightly Backup"
            isEnabled = false
            setWeekdays(0b01010101.toByte())
            time = 135
            triggerTarget = 99L
            type = Trigger.TRIGGER_TYPE_INTERVAL
        }

        val serialized = Json.encodeToString(original)
        val decoded = Trigger.fromString(serialized)

        assertEquals(original.id, decoded.id)
        assertEquals(original.title, decoded.title)
        assertEquals(original.isEnabled, decoded.isEnabled)
        assertEquals(original.getWeekdays(), decoded.getWeekdays())
        assertEquals(original.time, decoded.time)
        assertEquals(original.triggerTarget, decoded.triggerTarget)
        assertEquals(original.type, decoded.type)
    }

    @Test
    fun toString_isDebugFormatNotJson() {
        val trigger = Trigger(7L).apply {
            title = "Morning Sync"
        }
        assertFalse(trigger.toString().trimStart().startsWith("{"))
    }
}
