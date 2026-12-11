package com.androidharness.app.data.drive

import org.junit.Assert.*
import org.junit.Test

class DriveProtocolTest {
    @Test fun largeOffsets() {
        val size = 25L * 1024 * 1024 * 1024
        val offset = 20L * 1024 * 1024 * 1024
        assertEquals(offset, DriveProtocol.confirmedOffset("bytes=0-" + (offset - 1), size))
        assertEquals("bytes " + offset + "-" + (offset + 262143) + "/" + size,
            DriveProtocol.contentRange(offset, 262144, size))
        assertEquals(0L, DriveProtocol.confirmedOffset(null, size))
    }
    @Test fun invalidRangesRejected() {
        listOf("bytes=1-9", "bytes=0-10", "bytes=0--1", "junk").forEach {
            assertTrue(runCatching { DriveProtocol.confirmedOffset(it, 10L) }.isFailure)
        }
        assertTrue(runCatching { DriveProtocol.contentRange(9, 2, 10) }.isFailure)
    }
    @Test fun remoteVerificationRequiresBothFields() {
        val md5 = "d41d8cd98f00b204e9800998ecf8427e"
        assertTrue(DriveProtocol.verified(4, md5, 4, md5.uppercase()))
        assertFalse(DriveProtocol.verified(4, md5, 5, md5))
        assertFalse(DriveProtocol.verified(4, md5, 4, ""))
        assertFalse(DriveProtocol.verified(4, md5, 4, "a".repeat(32)))
    }
    @Test fun retryPolicy() {
        assertTrue(DriveProtocol.retryable(429))
        assertTrue(DriveProtocol.retryable(503))
        assertFalse(DriveProtocol.retryable(403))
        assertFalse(DriveProtocol.retryable(404))
    }
}
