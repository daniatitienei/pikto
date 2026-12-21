package pikto.images

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class DisparityImageTest {

    @Test
    fun `values are stretched from the nearest to the farthest`() {
        val bytes = floatArrayOf(0.5f, 1.0f, 1.5f).normalizedToBytes()

        assertContentEquals(byteArrayOf(0, 127, 255.toByte()), bytes)
    }

    @Test
    fun `holes in the map stay black and do not skew the range`() {
        val bytes = floatArrayOf(Float.NaN, 2f, 4f, Float.POSITIVE_INFINITY).normalizedToBytes()

        assertContentEquals(byteArrayOf(0, 0, 255.toByte(), 0), bytes)
    }

    @Test
    fun `a flat map is black rather than a division by zero`() {
        assertContentEquals(byteArrayOf(0, 0), floatArrayOf(3f, 3f).normalizedToBytes())
    }

    @Test
    fun `a map with nothing finite in it is no map`() {
        assertNull(floatArrayOf(Float.NaN).normalizedToBytes())
    }
}
