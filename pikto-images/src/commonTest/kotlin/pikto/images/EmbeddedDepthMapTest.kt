package pikto.images

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmbeddedDepthMapTest {

    private val depthPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6)
    private val confidencePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 9, 9)

    private fun dynamicDepthXmp(
        depthUri: String = "android/depthmap",
        semantic: String = "Depth",
        depthLength: Int = depthPng.size,
    ): String = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description
                xmlns:Device="http://ns.google.com/photos/dd/1.0/device/"
                xmlns:Container="http://ns.google.com/photos/dd/1.0/container/"
                xmlns:Item="http://ns.google.com/photos/dd/1.0/item/"
                xmlns:DepthMap="http://ns.google.com/photos/dd/1.0/depthmap/">
              <Device:Container><Container:Directory><rdf:Seq>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Length="0" Item:DataURI="primary_image"/></rdf:li>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/png" Item:Length="$depthLength" Item:DataURI="android/depthmap"/></rdf:li>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/png" Item:Length="${confidencePng.size}" Item:DataURI="android/confidencemap"/></rdf:li>
              </rdf:Seq></Container:Directory></Device:Container>
              <Device:Cameras><rdf:Seq><rdf:li rdf:parseType="Resource">
                <Camera:DepthMap DepthMap:Format="RangeInverse" DepthMap:ItemSemantic="$semantic" DepthMap:DepthURI="$depthUri" DepthMap:ConfidenceURI="android/confidencemap"/>
              </rdf:li></rdf:Seq></Device:Cameras>
            </rdf:Description>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent()

    @Test
    fun `a dynamic depth map is found by counting back from the end of the file`() {
        val file = jpeg(standardXmp = dynamicDepthXmp()) + depthPng + confidencePng

        assertContentEquals(depthPng, findEmbeddedDepthMap(file))
    }

    @Test
    fun `metadata split across extended xmp chunks is put back together`() {
        val xmp = dynamicDepthXmp().encodeToByteArray()
        val half = xmp.size / 2
        val file = jpeg(
            standardXmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/"/>""",
            extendedChunks = listOf(
                Triple(xmp.size, half, xmp.copyOfRange(half, xmp.size)),
                Triple(xmp.size, 0, xmp.copyOfRange(0, half)),
            ),
        ) + depthPng + confidencePng

        assertContentEquals(depthPng, findEmbeddedDepthMap(file))
    }

    @Test
    fun `a segmentation mask is not a depth map`() {
        val file = jpeg(standardXmp = dynamicDepthXmp(semantic = "Segmentation")) + depthPng + confidencePng

        assertNull(findEmbeddedDepthMap(file))
    }

    @Test
    fun `a depth uri naming no item finds nothing`() {
        val file = jpeg(standardXmp = dynamicDepthXmp(depthUri = "android/missing")) + depthPng + confidencePng

        assertNull(findEmbeddedDepthMap(file))
    }

    @Test
    fun `lengths that do not land on an image find nothing`() {
        val file = jpeg(standardXmp = dynamicDepthXmp(depthLength = depthPng.size - 2)) + depthPng + confidencePng

        assertNull(findEmbeddedDepthMap(file))
    }

    @Test
    fun `a 2014 depth map is decoded out of the xmp`() {
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description xmlns:GDepth="http://ns.google.com/photos/1.0/depthmap/"
                GDepth:Format="RangeInverse" GDepth:Mime="image/png" GDepth:Data="${Base64.encode(depthPng)}"/>
            </rdf:RDF></x:xmpmeta>
        """.trimIndent()

        assertContentEquals(depthPng, findEmbeddedDepthMap(jpeg(standardXmp = xmp)))
    }

    @Test
    fun `photos without depth find nothing`() {
        assertNull(findEmbeddedDepthMap(jpeg(standardXmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/"/>""")))
        assertNull(findEmbeddedDepthMap(jpeg(standardXmp = null)))
        assertNull(findEmbeddedDepthMap(depthPng))
        assertNull(findEmbeddedDepthMap(ByteArray(0)))
    }

    @Test
    fun `the standard and extended packets are read in that order`() {
        val file = jpeg(
            standardXmp = "standard",
            extendedChunks = listOf(Triple(8, 0, "extended".encodeToByteArray())),
        )

        assertEquals("standardextended", readJpegXmp(file))
    }

    /**
     * A minimal JPEG: SOI, the XMP segments, an unrelated APP0, then a start of scan and some
     * entropy-coded bytes the reader must stop before.
     */
    private fun jpeg(
        standardXmp: String?,
        extendedChunks: List<Triple<Int, Int, ByteArray>> = emptyList(),
    ): ByteArray {
        val out = mutableListOf<Byte>()
        out += listOf(0xFF.toByte(), 0xD8.toByte())
        out += segment(0xE0, "JFIF\u0000".encodeToByteArray())
        if (standardXmp != null) {
            out += segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000".encodeToByteArray() + standardXmp.encodeToByteArray())
        }
        for ((total, offset, chunk) in extendedChunks) {
            val header = "http://ns.adobe.com/xmp/extension/\u0000".encodeToByteArray() +
                "0123456789ABCDEF0123456789ABCDEF".encodeToByteArray() +
                int32(total) + int32(offset)
            out += segment(0xE1, header + chunk)
        }
        out += segment(0xDA, byteArrayOf(0, 1, 2))
        out += listOf(0x12, 0x34, 0xFF.toByte(), 0xD9.toByte())
        return out.toByteArray()
    }

    private fun segment(marker: Int, payload: ByteArray): List<Byte> {
        val length = payload.size + 2
        return listOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + payload.toList()
    }

    private fun int32(value: Int): ByteArray = byteArrayOf(
        (value shr 24).toByte(),
        (value shr 16).toByte(),
        (value shr 8).toByte(),
        value.toByte(),
    )
}
