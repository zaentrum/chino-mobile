package cloud.nalet.chino.mobile.data.devices

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The stream as the contract writes it (people.md, A person's own devices);
 *  a line the document wraps is one line here. */
private val CONTRACT = """
event: hello
data: {"ref":"d_7Qm…","devices":[{"ref":"d_x81…","name":"Living Room TV","kind":"tv","connected":true,"can":["play","pause","…"],"playing":{"session":"…","itemId":"…","extraId":null,"title":"Pioneer One","code":"S01E03","state":"playing","positionSec":1043,"ageMs":400,"durationSec":2483,"rate":1,"audio":"a0","subtitle":null,"volume":80,"muted":false,"part":null,"startedAt":"2026-11-15T18:42:00Z"}}]}

event: gone
data: {"ref":"d_x81…"}

event: ask
data: {"id":"…","from":"Alex's phone","do":"seek","positionSec":1200}

event: catalog
data: {…what GET /api/v1/events sends…}

""".trimStart('\n')

class DeviceEventsTest {
    private fun read(stream: String): List<EventLines.Said> {
        val lines = EventLines()
        return stream.split('\n').mapNotNull { lines.line(it) }
    }

    @Test
    fun theContractsStreamIsRead() {
        val events = read(CONTRACT).filterIsInstance<EventLines.Said.Event>()
        assertEquals(listOf("hello", "gone", "ask", "catalog"), events.map { it.name })

        val hello = (deviceEvent(events[0].name, events[0].data) as DeviceEvent.Hello).hello
        assertEquals("d_7Qm…", hello.ref)
        val device = hello.devices.single()
        assertEquals("Living Room TV", device.name)
        assertEquals("tv", device.kind)
        assertTrue(device.connected)
        assertEquals(listOf("play", "pause", "…"), device.can)
        val playing = device.playing!!
        assertEquals("Pioneer One", playing.title)
        assertEquals("S01E03", playing.code)
        assertEquals("playing", playing.state)
        assertEquals(1043, playing.positionSec)
        assertEquals(400L, playing.ageMs)
        assertEquals(2483, playing.durationSec)
        assertEquals(1.0, playing.rate)
        assertNull(playing.subtitle)
        assertEquals("2026-11-15T18:42:00Z", playing.startedAt)

        assertEquals(DeviceEvent.Gone("d_x81…"), deviceEvent(events[1].name, events[1].data))
        val ask = (deviceEvent(events[2].name, events[2].data) as DeviceEvent.Ask).ask
        assertEquals("seek", ask.what)
        assertEquals("Alex's phone", ask.from)
        assertNull(deviceEvent(events[3].name, events[3].data))
    }

    @Test
    fun commentsAreSaidAndAreNoEvents() {
        assertEquals(
            listOf(EventLines.Said.Comment("connected"), EventLines.Said.Comment("hb"), EventLines.Said.Comment("replaced")),
            read(": connected\n\n: hb\n\n: replaced\n\n"),
        )
    }

    @Test
    fun anEventWithoutItsEmptyLineIsNotOne() {
        assertEquals(emptyList(), read("event: gone\ndata: {\"ref\":\"d\"}"))
    }

    @Test
    fun whatItCannotReadIsPassedBy() {
        assertNull(deviceEvent("hello", "{\"devices\":["))
        assertNull(deviceEvent("hello", "{}"))
        assertNull(deviceEvent("later", "{}"))
    }

    @Test
    fun anAskHoldsUntilItsTimeByTheServersClock() {
        val ask = (deviceEvent("ask", """{"id":"a","do":"pause","until":10000,"cast":true}""") as DeviceEvent.Ask).ask
        assertTrue(ask.cast)
        assertTrue(ask.holds(nowMs = 4_000, offsetMs = 6_000))
        assertFalse(ask.holds(nowMs = 4_001, offsetMs = 6_000))
    }
}
