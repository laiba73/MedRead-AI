package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoskHypothesisTest {

    @Test
    fun extractsTextFromVoskResultJson() {
        assertEquals("scan", VoskHypothesis.text("{\"text\":\"scan\"}"))
        assertEquals("[unk]", VoskHypothesis.text("{\"text\":\"[unk]\"}"))
    }

    @Test
    fun returnsNullForJsonWithoutText() {
        assertNull(VoskHypothesis.text("{}"))
        assertNull(VoskHypothesis.text("not json"))
    }
}
