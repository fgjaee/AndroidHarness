package com.androidharness.app.data.drive

/** Pure helpers; byte offsets must remain Long even for 20+ GB archives. */
internal object DriveProtocol {
    const val CHUNK = 8 * 1024 * 1024

    fun confirmedOffset(range: String?, size: Long): Long {
        if (range.isNullOrBlank()) return 0
        val end = Regex("^bytes=0-([0-9]+)$").matchEntire(range.trim())?.groupValues?.get(1)?.toLongOrNull()
            ?: error("Invalid Drive range")
        require(end >= 0 && end < size) { "Drive offset outside source" }
        return end + 1
    }

    fun contentRange(offset: Long, length: Int, size: Long): String {
        require(offset >= 0 && length > 0 && offset < size && length.toLong() <= size - offset)
        return "bytes " + offset + "-" + (offset + length - 1) + "/" + size
    }

    fun verified(localSize: Long, localMd5: String, remoteSize: Long, remoteMd5: String): Boolean =
        localSize >= 0 && localSize == remoteSize &&
            Regex("[0-9a-fA-F]{32}").matches(localMd5) &&
            Regex("[0-9a-fA-F]{32}").matches(remoteMd5) &&
            localMd5.equals(remoteMd5, ignoreCase = true)

    fun retryable(code: Int) = code == 408 || code == 429 || code in 500..599
}
