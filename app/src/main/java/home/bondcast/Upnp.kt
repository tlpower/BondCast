package home.bondcast

import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

const val AV = "AVTransport"
const val CM = "ConnectionManager"
const val RC = "RenderingControl"
const val DEVICE = "urn:schemas-upnp-org:device:MediaRenderer:1"
const val USER_AGENT = "BondCast/${BuildConfig.VERSION_NAME}"
const val SERVER = "Android/10 UPnP/1.0 $USER_AGENT"
const val XML = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
const val SINK = "http-get:*:video/mp4:*,http-get:*:video/mpeg:*,http-get:*:application/x-mpegURL:*,http-get:*:application/vnd.apple.mpegurl:*,http-get:*:audio/mpeg:*,http-get:*:audio/mp4:*"

fun service(name: String) = "urn:schemas-upnp-org:service:$name:1"
fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
fun duration(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.US, "%02d:%02d:%02d", s/3600, s/60%60, s%60)
}
fun seconds(value: String): Long {
    val parts = value.substringBefore('.').split(':').map { it.toLong() }
    require(parts.size == 3 && parts[0] in 0..9999 && parts[1] in 0..59 && parts[2] in 0..59)
    return parts[0]*3600 + parts[1]*60 + parts[2]
}
fun playable(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme?.lowercase() in setOf("http","https") && uri.host != null && uri.userInfo == null &&
        !uri.host.equals("localhost", true) && !uri.host.startsWith("127.") &&
        uri.host !in setOf("0.0.0.0","[::1]") && value.length <= 8192
}.getOrDefault(false)

data class Playback(val uri: String = "", val status: String = "NO_MEDIA_PRESENT",
                    val position: Long = 0, val length: Long = 0, val volume: Int = 80, val muted: Boolean = false)
data class Command(val action: String, val args: Map<String, String> = emptyMap())
class Fault(val code: Int, val reason: String) : Exception(reason)

object Upnp {
    // Arguments before | are inputs, remaining names are response fields.
    val actions = mapOf(
        AV to mapOf(
            "SetAVTransportURI" to "InstanceID CurrentURI CurrentURIMetaData|",
            "Play" to "InstanceID Speed|", "Pause" to "InstanceID|", "Stop" to "InstanceID|",
            "Seek" to "InstanceID Unit Target|",
            "GetTransportInfo" to "InstanceID|CurrentTransportState CurrentTransportStatus CurrentSpeed",
            "GetPositionInfo" to "InstanceID|Track TrackDuration TrackMetaData TrackURI RelTime AbsTime RelCount AbsCount",
            "GetMediaInfo" to "InstanceID|NrTracks MediaDuration CurrentURI CurrentURIMetaData NextURI NextURIMetaData PlayMedium RecordMedium WriteStatus",
            "GetTransportSettings" to "InstanceID|PlayMode RecQualityMode",
            "GetCurrentTransportActions" to "InstanceID|Actions"
        ),
        RC to mapOf("GetVolume" to "InstanceID Channel|CurrentVolume", "SetVolume" to "InstanceID Channel DesiredVolume|",
            "GetMute" to "InstanceID Channel|CurrentMute", "SetMute" to "InstanceID Channel DesiredMute|"),
        CM to mapOf("GetProtocolInfo" to "|Source Sink","GetCurrentConnectionIDs" to "|ConnectionIDs",
            "GetCurrentConnectionInfo" to "ConnectionID|RcsID AVTransportID ProtocolInfo PeerConnectionManager PeerConnectionID Direction Status")
    )

    fun device(uuid: String) = XML + """<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
        <specVersion><major>1</major><minor>0</minor></specVersion><device><deviceType>$DEVICE</deviceType>
        <friendlyName>BondCast</friendlyName><manufacturer>BondCast</manufacturer><modelName>BondCast TV</modelName>
        <modelNumber>1</modelNumber><UDN>$uuid</UDN><dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>
        <serviceList>""" + actions.keys.joinToString("") {
        """<service><serviceType>${service(it)}</serviceType><serviceId>urn:upnp-org:serviceId:$it</serviceId>
        <SCPDURL>/$it.xml</SCPDURL><controlURL>/control/$it</controlURL><eventSubURL>/event/$it</eventSubURL></service>"""
    } + "</serviceList></device></root>"

    fun description(name: String): String {
        val fields = mutableSetOf<String>()
        val list = actions.getValue(name).map { (action, signature) ->
            val args = signature.split('|').mapIndexed { index, side ->
                side.split(' ').filter(String::isNotEmpty).joinToString("") {
                    fields.add(it)
                    "<argument><name>$it</name><direction>${if(index==0) "in" else "out"}</direction>" +
                        "<relatedStateVariable>$it</relatedStateVariable></argument>"
                }
            }.joinToString("")
            "<action><name>$action</name><argumentList>$args</argumentList></action>"
        }.joinToString("")
        if (name != CM) fields.add("LastChange")
        val vars = fields.joinToString("") {
            val type = when(it) {
                "InstanceID","Track","NrTracks" -> "ui4"
                "CurrentVolume","DesiredVolume" -> "ui2"
                "DesiredMute","CurrentMute" -> "boolean"
                "ConnectionID","RcsID","AVTransportID","PeerConnectionID","RelCount","AbsCount" -> "i4"
                else -> "string"
            }
            val event = if (it == "LastChange" || it in listOf("Source","Sink","ConnectionIDs")) "yes" else "no"
            """<stateVariable sendEvents="$event"><name>$it</name><dataType>$type</dataType></stateVariable>"""
        }
        return XML + """<scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion>
            <actionList>$list</actionList><serviceStateTable>$vars</serviceStateTable></scpd>"""
    }

    fun parse(name: String, body: ByteArray): Command {
        val raw = body.toString(Charsets.UTF_8)
        require(!raw.contains("<!DOCTYPE", true) && !raw.contains("<!ENTITY", true) && !raw.contains('\u0000'))
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val input = org.xml.sax.InputSource(ByteArrayInputStream(body)).apply { encoding = "UTF-8" }
        val soap = factory.newDocumentBuilder().parse(input).getElementsByTagNameNS("*","Body").item(0)
        val node = (0 until soap.childNodes.length).map { soap.childNodes.item(it) }.first { it.nodeType.toInt() == 1 }
        if (actions[name]?.containsKey(node.localName) != true || node.namespaceURI != service(name))
            throw Fault(401, "Invalid Action")
        val args = (0 until node.childNodes.length).map { node.childNodes.item(it) }
            .filter { it.nodeType.toInt() == 1 }.associate { it.localName to it.textContent.trim() }
        require(args["InstanceID"] == null || args["InstanceID"] == "0")
        return Command(node.localName, args)
    }

    fun envelope(content: String) = XML + """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>$content</s:Body></s:Envelope>"""

    fun fault(e: Fault) = envelope("""<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>${e.code}</errorCode><errorDescription>${e.reason}</errorDescription></UPnPError></detail></s:Fault>""")

    fun result(name: String, action: String, p: Playback): String {
        val current = if (p.uri.isEmpty()) "0" else "1"
        val fields = when(action) {
            "GetTransportInfo" -> listOf(p.status,"OK","1")
            "GetPositionInfo" -> listOf(current,duration(p.length),"",p.uri,duration(p.position),duration(p.position),"-1","-1")
            "GetMediaInfo" -> listOf(current,duration(p.length),p.uri,"","","","NETWORK","NOT_IMPLEMENTED","NOT_IMPLEMENTED")
            "GetTransportSettings" -> listOf("NORMAL","NOT_IMPLEMENTED")
            "GetCurrentTransportActions" -> listOf("Play,Pause,Stop,Seek")
            "GetVolume" -> listOf(p.volume.toString())
            "GetMute" -> listOf(if (p.muted) "1" else "0")
            "GetProtocolInfo" -> listOf("",SINK)
            "GetCurrentConnectionIDs" -> listOf("0")
            "GetCurrentConnectionInfo" -> listOf("0","0","http-get:*:*:*","","-1","Input","OK")
            else -> emptyList()
        }
        val names = actions.getValue(name).getValue(action).substringAfter('|').split(' ')
        val xml = names.zip(fields).joinToString("") { (key,v) -> "<$key>${escape(v)}</$key>" }
        return envelope("""<u:${action}Response xmlns:u="${service(name)}">$xml</u:${action}Response>""")
    }

    fun event(name: String, p: Playback): String {
        val values = when(name) {
            AV -> """<TransportState val="${p.status}"/><AVTransportURI val="${escape(p.uri)}"/><CurrentTrackDuration val="${duration(p.length)}"/>"""
            else -> """<Volume channel="Master" val="${p.volume}"/><Mute channel="Master" val="${if(p.muted) 1 else 0}"/>"""
        }
        val inner = """<Event xmlns="urn:schemas-upnp-org:metadata-1-0/${if(name==AV) "AVT" else "RCS"}/"><InstanceID val="0">$values</InstanceID></Event>"""
        val props = if (name == CM) "<e:property><Source/></e:property><e:property><Sink>$SINK</Sink></e:property><e:property><ConnectionIDs>0</ConnectionIDs></e:property>"
            else "<e:property><LastChange>${escape(inner)}</LastChange></e:property>"
        return XML + """<e:propertyset xmlns:e="urn:schemas-upnp-org:event-1-0">$props</e:propertyset>"""
    }
}
