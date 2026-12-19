package com.localclipping.app

import com.localclipping.app.data.ClipRepository
import com.localclipping.app.data.StorageManager
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageAndRepoTest {

    @Test
    fun `cleanParentTitle strips clip suffixes cleanly`() {
        assertEquals("My Podcast", ClipRepository.cleanParentTitle("My Podcast (Clip #2)"))
        assertEquals("Live Stream", ClipRepository.cleanParentTitle("Live Stream (Auto-Clip #1)"))
        assertEquals("Highlight", ClipRepository.cleanParentTitle("Highlight #3"))
    }

    @Test
    fun `formatBytes formats B KB MB GB accurately`() {
        assertEquals("512 B", StorageManager.formatBytes(512L))
        assertEquals("2.0 KB", StorageManager.formatBytes(2048L))
        assertEquals("1.5 MB", StorageManager.formatBytes(1_572_864L))
    }
}
