package com.droidsign.app.authentication

import android.util.Base64
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * Reads and writes property lists for talking to Apple's GrandSlam (GSA) service,
 * which uses "text/x-xml-plist" bodies. Supports encoding a request dict to XML,
 * and decoding a response that may be either XML or binary ("bplist00") plist data,
 * since this detail of Apple's servers is not officially documented and has been
 * observed to vary.
 *
 * Decoded values are one of: String, Boolean, Long, Double, ByteArray,
 * List<Any?>, Map<String, Any?>, or null.
 */
internal object PlistCodec {

    // ---------- Encoding (requests we send) ----------

    fun encodeXml(dict: Map<String, Any?>): ByteArray {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n")
        sb.append("<plist version=\"1.0\">\n")
        writeValue(sb, dict)
        sb.append("\n</plist>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    @Suppress("UNCHECKED_CAST")
    private fun writeValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> {}
            is Map<*, *> -> {
                sb.append("<dict>")
                for ((k, v) in value) {
                    sb.append("<key>").append(escape(k.toString())).append("</key>")
                    writeValue(sb, v)
                }
                sb.append("</dict>")
            }
            is List<*> -> {
                sb.append("<array>")
                for (item in value) writeValue(sb, item)
                sb.append("</array>")
            }
            is ByteArray -> {
                sb.append("<data>").append(Base64.encodeToString(value, Base64.NO_WRAP)).append("</data>")
            }
            is Boolean -> sb.append(if (value) "<true/>" else "<false/>")
            is Int, is Long -> sb.append("<integer>").append(value).append("</integer>")
            is Double, is Float -> sb.append("<real>").append(value).append("</real>")
            else -> sb.append("<string>").append(escape(value.toString())).append("</string>")
        }
    }

    // ---------- Decoding (responses Apple sends back) ----------

    fun decode(bytes: ByteArray): Any? {
        if (bytes.size > 8 && String(bytes, 0, 6, Charsets.US_ASCII) == "bplist") {
            return BinaryPlist(bytes).parseRoot()
        }
        return decodeXml(String(bytes, Charsets.UTF_8))
    }

    private fun decodeXml(text: String): Any? {
        val parser: XmlPullParser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(text))

        // Advance to the first element inside <plist>, which is the root value.
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name != "plist") break
            event = parser.next()
        }
        return if (event == XmlPullParser.END_DOCUMENT) null else readXmlValue(parser)
    }

    /** Called with the parser positioned at a START_TAG for the value to read. */
    private fun readXmlValue(parser: XmlPullParser): Any? {
        val tag = parser.name
        return when (tag) {
            "dict" -> {
                val map = LinkedHashMap<String, Any?>()
                var depth = 1
                parser.next()
                while (depth > 0) {
                    when (parser.eventType) {
                        XmlPullParser.START_TAG -> {
                            if (parser.name == "key") {
                                val key = parser.nextText()
                                // advance to the value element that follows the key
                                var ev = parser.eventType
                                while (ev != XmlPullParser.START_TAG) ev = parser.next()
                                map[key] = readXmlValue(parser)
                            } else {
                                depth++
                                parser.next()
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            depth--
                            if (depth > 0) parser.next()
                        }
                        else -> parser.next()
                    }
                }
                parser.next() // consume the matching </dict>
                map
            }
            "array" -> {
                val list = ArrayList<Any?>()
                parser.next()
                while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "array")) {
                    if (parser.eventType == XmlPullParser.START_TAG) {
                        list.add(readXmlValue(parser))
                    } else {
                        parser.next()
                    }
                }
                parser.next()
                list
            }
            "string" -> { val v = parser.nextText(); v }
            "integer" -> { val v = parser.nextText().trim().toLong(); v }
            "real" -> { val v = parser.nextText().trim().toDouble(); v }
            "true" -> { skipEmpty(parser); true }
            "false" -> { skipEmpty(parser); false }
            "data" -> {
                val raw = parser.nextText().replace("\n", "").replace(" ", "")
                Base64.decode(raw, Base64.DEFAULT)
            }
            "date" -> { val v = parser.nextText(); v }
            else -> { skipEmpty(parser); null }
        }
    }

    private fun skipEmpty(parser: XmlPullParser) {
        // Self-closing or empty elements like <true/>: just move past the tag.
        var depth = 1
        parser.next()
        while (depth > 0) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                else -> {}
            }
            if (depth > 0) parser.next()
        }
        parser.next()
    }

    /** Minimal binary-plist ("bplist00") reader, in case a GSA response ever uses it. */
    private class BinaryPlist(private val d: ByteArray) {
        private var offsetSize = 0
        private var refSize = 0
        private var numObjects = 0
        private var tableOffset = 0
        private var topObject = 0

        init {
            val trailer = d.size - 32
            offsetSize = d[trailer + 6].toInt() and 0xFF
            refSize = d[trailer + 7].toInt() and 0xFF
            numObjects = readUInt(trailer + 8, 8).toInt()
            topObject = readUInt(trailer + 16, 8).toInt()
            tableOffset = readUInt(trailer + 24, 8).toInt()
            require(offsetSize in 1..8 && refSize in 1..8) { "Bad plist trailer" }
        }

        fun parseRoot(): Any? = parseObject(topObject, 0)

        private fun readUInt(pos: Int, size: Int): Long {
            var v = 0L
            for (i in 0 until size) v = (v shl 8) or (d[pos + i].toLong() and 0xFF)
            return v
        }

        private fun offsetOf(index: Int): Int {
            require(index in 0 until numObjects) { "Bad object index" }
            return readUInt(tableOffset + index * offsetSize, offsetSize).toInt()
        }

        private fun parseObject(index: Int, depth: Int): Any? {
            require(depth <= 32) { "Plist nesting too deep" }
            var pos = offsetOf(index)
            val marker = d[pos].toInt() and 0xFF
            val type = marker shr 4
            val info = marker and 0x0F
            pos++

            if (type == 0x0) return when (info) { 0x8 -> false; 0x9 -> true; else -> null }
            if (type == 0x1) return readUInt(pos, 1 shl info)
            if (type == 0x2) {
                val size = 1 shl info
                val bits = readUInt(pos, size)
                return if (size == 4) java.lang.Float.intBitsToFloat(bits.toInt()).toDouble()
                else java.lang.Double.longBitsToDouble(bits)
            }
            if (type == 0x3) return null

            var length = info
            if (info == 0xF) {
                val intMarker = d[pos].toInt() and 0xFF
                val intSize = 1 shl (intMarker and 0x0F)
                length = readUInt(pos + 1, intSize).toInt()
                pos += 1 + intSize
            }
            require(length in 0..d.size) { "Bad length" }

            return when (type) {
                0x4 -> d.copyOfRange(pos, pos + length)
                0x5 -> String(d, pos, length, Charsets.US_ASCII)
                0x6 -> String(d, pos, length * 2, Charsets.UTF_16BE)
                0xA -> (0 until length).map {
                    parseObject(readUInt(pos + it * refSize, refSize).toInt(), depth + 1)
                }
                0xD -> {
                    val map = LinkedHashMap<Any?, Any?>()
                    for (i in 0 until length) {
                        val keyRef = readUInt(pos + i * refSize, refSize).toInt()
                        val valRef = readUInt(pos + (length + i) * refSize, refSize).toInt()
                        map[parseObject(keyRef, depth + 1)] = parseObject(valRef, depth + 1)
                    }
                    map
                }
                else -> null
            }
        }
    }
}
