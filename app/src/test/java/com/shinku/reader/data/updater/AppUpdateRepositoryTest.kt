package com.shinku.reader.data.updater

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppUpdateRepositoryTest {
    @Test
    fun updatesStayOnSignedChineseFork() {
        assertEquals("wyyqdg/ShinKu", GITHUB_REPO)
    }
}
