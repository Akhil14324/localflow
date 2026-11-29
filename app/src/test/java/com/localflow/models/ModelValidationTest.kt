package com.localflow.models

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelValidationTest {
    private val big = 60L * 1024 * 1024
    private fun header(magic: Int = 0x67676d6c, audioState: Int = 512, mels: Int = 80): ByteArray {
        val b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0, magic); b.putInt(4, 51864); b.putInt(12, audioState); b.putInt(36, mels)
        return b.array()
    }
    @Test fun validBaseHeader() = assertNull(ModelManager.validateHeader(header(), big))
    @Test fun rejectsBadMagic() = assertNotNull(ModelManager.validateHeader(header(magic = 0x12345678), big))
    @Test fun rejectsTinyFile() = assertNotNull(ModelManager.validateHeader(header(), 1000))
    @Test fun rejectsShortHeader() = assertNotNull(ModelManager.validateHeader(ByteArray(10), big))
    @Test fun rejectsWeirdDims() = assertNotNull(ModelManager.validateHeader(header(audioState = 7), big))
}
