package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VoskGrammarTest {

    @Test
    fun grammarContainsExactlyTheDocumentedCommandsPlusUnk() {
        val json = VoskGrammar.json()
        assertEquals(
            "[\"scan\", \"start scan\", \"start scanning\", \"repeat\", \"torch on\", \"torch off\", \"stop\", \"[unk]\"]",
            json,
        )
    }

    @Test
    fun commandListMatchesTheParserPhrases() {
        assertEquals(VoiceCommandParser.COMMAND_PHRASES, VoskGrammar.COMMANDS)
    }
}
