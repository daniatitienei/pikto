package pikto.images

import kotlin.io.encoding.Base64

/**
 * The encoded depth image (JPEG or PNG) carried inside a photo file, or `null` if it has none this
 * reader understands.
 *
 * Two formats are read, both of which keep their metadata in the JPEG's XMP:
 * - **Dynamic Depth 1.0**, what Pixel and most Android cameras write for Portrait shots. The XMP
 *   lists the files appended after the JPEG, in order, with their lengths, and the depth map names
 *   the one that holds it. The appended files run to the end of the file, so the depth image is
 *   found by counting back from the end.
 * - **The 2014 depth map format** Google Camera's Lens Blur wrote, which base64-encodes the depth
 *   image straight into the XMP.
 *
 * Both encode the nearest point as black. The image is returned as stored: inverting it to the
 * near-is-bright convention Pikto reports in is the caller's job, after decoding.
 */
internal fun findEmbeddedDepthMap(file: ByteArray): ByteArray? {
    val xmp = readJpegXmp(file) ?: return null
    return dynamicDepthMap(file, xmp) ?: legacyDepthMap(xmp)
}

/**
 * The standard XMP packet followed by the extended one. Extended XMP is where anything past the
 * 64 KB a JPEG segment can hold goes, and Dynamic Depth's metadata is nearly always that large, so
 * reading only the standard packet would miss it. The extended packet arrives in chunks, each
 * carrying its offset into the whole.
 */
internal fun readJpegXmp(file: ByteArray): String? {
    if (file.size < 4 || file.u8(0) != 0xFF || file.u8(1) != 0xD8) return null
    var standard: String? = null
    var extended: ByteArray? = null
    var position = 2
    while (position + 4 <= file.size) {
        if (file.u8(position) != 0xFF) break
        val marker = file.u8(position + 1)
        when (marker) {
            // Fill bytes before a marker.
            0xFF -> {
                position++
                continue
            }
            // Start of scan: the metadata segments are all behind us.
            0xDA, 0xD9 -> break
        }
        val length = file.u16(position + 2)
        val payloadStart = position + 4
        val payloadEnd = position + 2 + length
        if (length < 2 || payloadEnd > file.size) break
        if (marker == APP1) {
            when {
                file.startsWith(STANDARD_XMP, payloadStart) ->
                    standard = file.decodeToString(payloadStart + STANDARD_XMP.size, payloadEnd)
                file.startsWith(EXTENDED_XMP, payloadStart) -> {
                    // GUID (32 bytes), full length (4), this chunk's offset (4), then the chunk.
                    val header = payloadStart + EXTENDED_XMP.size
                    if (header + 40 <= payloadEnd) {
                        val total = file.u32(header + 32)
                        val offset = file.u32(header + 36)
                        val chunk = header + 40
                        if (total in 1..file.size) {
                            val buffer = extended ?: ByteArray(total).also { extended = it }
                            val count = minOf(payloadEnd - chunk, buffer.size - offset)
                            if (offset >= 0 && count > 0) file.copyInto(buffer, offset, chunk, chunk + count)
                        }
                    }
                }
            }
        }
        position = payloadEnd
    }
    if (standard == null && extended == null) return null
    return standard.orEmpty() + extended?.decodeToString().orEmpty()
}

private fun dynamicDepthMap(file: ByteArray, xmp: String): ByteArray? {
    val depthPrefixes = prefixesBoundTo(xmp, DYNAMIC_DEPTH_MAP_NAMESPACE)
    val itemPrefixes = prefixesBoundTo(xmp, DYNAMIC_DEPTH_ITEM_NAMESPACE)
    if (depthPrefixes.isEmpty() || itemPrefixes.isEmpty()) return null

    // A camera can carry a segmentation mask in the same element shape. Only a depth map will do.
    val depthUri = elementsWithAttribute(xmp, depthPrefixes, "DepthURI")
        .firstOrNull { attributes -> (attributes["ItemSemantic"] ?: "Depth") == "Depth" }
        ?.get("DepthURI")
        ?: return null

    val items = elementsWithAttribute(xmp, itemPrefixes, "Mime")
    val index = items.indexOfFirst { it["DataURI"] == depthUri }
    // Index 0 is the primary image itself, which is never the depth map.
    if (index < 1) return null

    // The items after the primary image are packed back to back up to the end of the file.
    val lengths = items.drop(index).map { it["Length"]?.toIntOrNull() ?: return null }
    if (lengths.any { it <= 0 }) return null
    val start = file.size - lengths.sumOf(Int::toLong)
    val end = start + lengths.first()
    if (start < 0 || end > file.size) return null
    return file.copyOfRange(start.toInt(), end.toInt()).takeIf(::isEncodedImage)
}

private fun legacyDepthMap(xmp: String): ByteArray? {
    val prefixes = prefixesBoundTo(xmp, LEGACY_DEPTH_MAP_NAMESPACE)
    for (prefix in prefixes) {
        val encoded = Regex("""\b$prefix:Data\s*=\s*"([^"]+)"""").find(xmp)?.groupValues?.get(1)
            ?: Regex("""<$prefix:Data>([^<]+)</$prefix:Data>""").find(xmp)?.groupValues?.get(1)
            ?: continue
        val bytes = runCatching { Base64.decode(encoded.filterNot(Char::isWhitespace)) }.getOrNull()
        if (bytes != null && isEncodedImage(bytes)) return bytes
    }
    return null
}

/** Every prefix the document binds to [namespace], with or without its trailing slash. */
private fun prefixesBoundTo(xmp: String, namespace: String): Set<String> {
    val uri = Regex.escape(namespace.trimEnd('/'))
    return Regex("""xmlns:([\w.-]+)\s*=\s*"$uri/?"""").findAll(xmp).map { it.groupValues[1] }.toSet()
}

/**
 * The attributes of every element that has a [prefixes]-qualified [attribute], in document order,
 * keyed by local name. Dynamic Depth writers put item and depth map properties in attributes; the
 * element form RDF also allows is not read.
 */
private fun elementsWithAttribute(
    xmp: String,
    prefixes: Set<String>,
    attribute: String,
): List<Map<String, String>> {
    val tags = Regex("""<[\w.-]+:[\w.-]+\b[^>]*>""").findAll(xmp)
    return tags.mapNotNull { tag ->
        val attributes = Regex("""([\w.-]+):([\w.-]+)\s*=\s*"([^"]*)"""").findAll(tag.value)
            .filter { it.groupValues[1] in prefixes }
            .associate { it.groupValues[2] to it.groupValues[3] }
        attributes.takeIf { attribute in it }
    }.toList()
}

private fun isEncodedImage(bytes: ByteArray): Boolean =
    bytes.startsWith(JPEG_SIGNATURE, 0) || bytes.startsWith(PNG_SIGNATURE, 0)

private fun ByteArray.startsWith(prefix: ByteArray, at: Int): Boolean {
    if (at < 0 || at + prefix.size > size) return false
    for (i in prefix.indices) if (this[at + i] != prefix[i]) return false
    return true
}

private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF

private fun ByteArray.u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

private fun ByteArray.u32(at: Int): Int =
    (u8(at) shl 24) or (u8(at + 1) shl 16) or (u8(at + 2) shl 8) or u8(at + 3)

private const val APP1 = 0xE1
private val STANDARD_XMP = "http://ns.adobe.com/xap/1.0/\u0000".encodeToByteArray()
private val EXTENDED_XMP = "http://ns.adobe.com/xmp/extension/\u0000".encodeToByteArray()
private val JPEG_SIGNATURE = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)

private const val DYNAMIC_DEPTH_MAP_NAMESPACE = "http://ns.google.com/photos/dd/1.0/depthmap/"
private const val DYNAMIC_DEPTH_ITEM_NAMESPACE = "http://ns.google.com/photos/dd/1.0/item/"
private const val LEGACY_DEPTH_MAP_NAMESPACE = "http://ns.google.com/photos/1.0/depthmap/"
