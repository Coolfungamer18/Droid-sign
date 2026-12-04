package com.droidsign.app.ipa_manager

/**
 * Minimal Info.plist reader. IPAs normally contain a binary plist ("bplist00");
 * XML plists are handled with a simple string-key matcher.
 */
object PlistParser {

    /** True for exactly Payload/<Name>.app/Info.plist (not nested apps or extensions). */
    fun isTopLevelInfoPlist(entryName: String): Boolean {
        val parts = entryName.split("/")
        return parts.size == 3 &&
            parts[0] == "Payload" &&
            parts[1].endsWith(".app") &&
            parts[2] == "Info.plist"
    }

    fun parse(data: ByteArray): Map<String, Any?>? {
        return try {
            if (data.size > 40 && String(data, 0, 6, Charsets.US_ASCII) == "bplist") {
                parseBinary(data)
            } else {
                parseXml(String(data, Charsets.UTF_8))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseXml(text: String): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        val regex = Regex("<key>([^<]+)</key>\\s*<string>([^<]*)</string>")
        for (m in regex.findAll(text)) {
            if (!result.containsKey(m.groupValues[1])) {
                result[m.groupValues[1]] = m.groupValues[2]
            }
        }
        return result
    }

    private fun parseBinary(d: ByteArray): Map<String, Any?> {
        val trailer = d.size - 32
        val reader = BinaryReader(d)
        reader.offsetSize = d[trailer + 6].toInt() and 0xFF
        reader.refSize = d[trailer + 7].toInt() and 0xFF
        reader.numObjects = reader.readUInt(trailer + 8, 8).toInt()
        val top = reader.readUInt(trailer + 16, 8).toInt()
        reader.tableOffset = reader.readUInt(trailer + 24, 8).toInt()
        if (reader.offsetSize !in 1..8 || reader.refSize !in 1..8) {
            throw IllegalArgumentException("Bad plist trailer")
        }
        val root = reader.parseObject(top, 0)
        val map = LinkedHashMap<String, Any?>()
        if (root is Map<*, *>) {
            for ((k, v) in root) {
                if (k is String) map[k] = v
            }
        }
        return map
    }

    private class BinaryReader(private val d: ByteArray) {
        var offsetSize = 0
        var refSize = 0
        var numObjects = 0
        var tableOffset = 0

        fun readUInt(pos: Int, size: Int): Long {
            var v = 0L
            for (i in 0 until size) {
                v = (v shl 8) or (d[pos + i].toLong() and 0xFF)
            }
            return v
        }

        private fun offsetOf(index: Int): Int {
            if (index < 0 || index >= numObjects) throw IllegalArgumentException("Bad object index")
            return readUInt(tableOffset + index * offsetSize, offsetSize).toInt()
        }

        fun parseObject(index: Int, depth: Int): Any? {
            if (depth > 32) throw IllegalArgumentException("Plist nesting too deep")
            var pos = offsetOf(index)
            val marker = d[pos].toInt() and 0xFF
            val type = marker shr 4
            val info = marker and 0x0F
            pos++

            if (type == 0x0) {
                return when (info) {
                    0x8 -> false
                    0x9 -> true
                    else -> null
                }
            }
            if (type == 0x1) {
                return readUInt(pos, 1 shl info)
            }
            if (type == 0x2) {
                val size = 1 shl info
                val bits = readUInt(pos, size)
                return if (size == 4) {
                    java.lang.Float.intBitsToFloat(bits.toInt()).toDouble()
                } else {
                    java.lang.Double.longBitsToDouble(bits)
                }
            }
            if (type == 0x3) return null

            var length = info
            if (info == 0xF && (type == 0x4 || type == 0x5 || type == 0x6 || type == 0xA || type == 0xD)) {
                val intMarker = d[pos].toInt() and 0xFF
                val intSize = 1 shl (intMarker and 0x0F)
                length = readUInt(pos + 1, intSize).toInt()
                pos += 1 + intSize
            }
            if (length < 0 || length > d.size) throw IllegalArgumentException("Bad length")

            return when (type) {
                0x4 -> d.copyOfRange(pos, pos + length)
                0x5 -> String(d, pos, length, Charsets.US_ASCII)
                0x6 -> String(d, pos, length * 2, Charsets.UTF_16BE)
                0xA -> {
                    val items = ArrayList<Any?>()
                    for (i in 0 until length) {
                        val ref = readUInt(pos + i * refSize, refSize).toInt()
                        items.add(parseObject(ref, depth + 1))
                    }
                    items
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
