package com.studynote.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Begent Store 업데이트 API 규격서 §3 버전 비교 규칙 */
class StoreUpdateTest {
    private fun newer(a: String, b: String) = StoreUpdate.isNewer(a, b)

    @Test fun numeric() {
        assertTrue(newer("1.3.0", "1.2.0"))
        assertTrue(newer("1.10", "1.9"))
        assertTrue(newer("2", "1.9.9"))
        assertFalse(newer("1.0", "1.0.0"))
        assertFalse(newer("1.2.0", "1.2.0"))
        assertFalse(newer("1.2.0", "1.3.0"))      // 개발 중인 앱(스토어보다 높음)에는 알리지 않음
    }

    @Test fun prefixAndSpaces() {
        assertTrue(newer("v1.2.1", " 1.2.0 "))
        assertFalse(newer("V1.2.0", "1.2.0"))
    }

    @Test fun suffix() {
        assertTrue(newer("1.0.0", "1.0.0-beta"))
        assertFalse(newer("1.0.0-beta", "1.0.0"))
        assertTrue(newer("1.0.0-beta.10", "1.0.0-beta.2"))
    }

    @Test fun notComparable() {
        assertTrue(newer("latest", "1.0.0"))
        assertFalse(newer("abc", "abc"))
    }
}
