package home.bondcast

import org.junit.Assert.*
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

class UpnpTest {
    private fun xml(data: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(data.byteInputStream())

    @Test fun discoveryDocuments() {
        val doc = xml(Upnp.device("uuid:sample"))
        assertEquals(3,doc.getElementsByTagName("service").length)
        for ((service,actions) in Upnp.actions) {
            assertEquals(actions.size,xml(Upnp.description(service)).getElementsByTagName("action").length)
            for (a in actions.keys) xml(Upnp.result(service,a,Playback()))
        }
    }

    @Test fun escapedUrlsSurviveRoundTrip() {
        val url = "https://example.org/song?a=1&b=2"
        val soap = Upnp.envelope("""<u:SetAVTransportURI xmlns:u="${service(AV)}"><InstanceID>0</InstanceID><CurrentURI>${escape(url)}</CurrentURI></u:SetAVTransportURI>""")
        assertEquals(url,Upnp.parse(AV,soap.toByteArray()).args["CurrentURI"])
        val reply = xml(Upnp.result(AV,"GetPositionInfo",Playback(url)))
        assertEquals(url,reply.getElementsByTagName("TrackURI").item(0).textContent)
        val event = xml(Upnp.event(AV,Playback(url)))
        val inner = xml(event.getElementsByTagName("LastChange").item(0).textContent)
        assertEquals(url,inner.getElementsByTagName("AVTransportURI").item(0).attributes.getNamedItem("val").nodeValue)
    }

    @Test fun disallowUnexpectedInputs() {
        for (v in listOf("file:///a","content://test","http://localhost/x","http://user@host/x","http://127.0.0.1/","ftp://test"))
            assertFalse(playable(v))
        assertTrue(playable("http://192.168.1.3:4000/test.mp4"))
        assertThrows(IllegalArgumentException::class.java) { Upnp.parse(AV,"<!DOCTYPE doc><doc/>".toByteArray()) }
        assertThrows(Fault::class.java) {
            Upnp.parse(AV,Upnp.envelope("""<u:Play xmlns:u="${service(RC)}"/>""").toByteArray())
        }
    }

    @Test fun timeAndSeek() {
        assertEquals(3732L,seconds("01:02:12.000"))
        assertEquals("01:02:12",duration(3732999))
        assertThrows(IllegalArgumentException::class.java) { seconds("00:75:20") }
    }
}
