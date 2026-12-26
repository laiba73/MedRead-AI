package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun requiredCommandsAreMatched() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Scan"))
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Start Scan"))
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Start Scanning"))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("Repeat"))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("Torch on"))
        assertEquals(VoiceCommand.TORCH_OFF, VoiceCommandParser.parse("Torch off"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("Stop"))
    }

    @Test
    fun caseSpacingAndPunctuationAreNormalised() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("  sCaN!  "))
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("START   SCANNING."))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("Repeat."))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("TORCH   ON."))
        assertEquals(VoiceCommand.TORCH_OFF, VoiceCommandParser.parse("torch off!"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("STOP!!!"))
    }

    @Test
    fun onlyTheDocumentedCommandsAreAccepted() {
        assertNull(VoiceCommandParser.parse("Read"))
        assertNull(VoiceCommandParser.parse("read the medicine box"))
        assertNull(VoiceCommandParser.parse("turn flashlight on"))
        assertNull(VoiceCommandParser.parse("turn the torch off"))
        assertNull(VoiceCommandParser.parse("stop scanning"))
        assertNull(VoiceCommandParser.parse("quiet"))
        assertNull(VoiceCommandParser.parse("cancel"))
    }

    @Test
    fun sentencesThatMerelyContainACommandAreRejected() {
        assertNull(VoiceCommandParser.parse("do not scan this box"))
        assertNull(VoiceCommandParser.parse("please repeat the result tomorrow"))
        assertNull(VoiceCommandParser.parse("the torch is on the table"))
        assertNull(VoiceCommandParser.parse("stop the bus"))
        assertNull(VoiceCommandParser.parse("I want to read a book"))
    }

    @Test
    fun appSpokenOutputNeverTriggersACommand() {
        assertNull(VoiceCommandParser.parse("Scanning"))
        assertNull(VoiceCommandParser.parse("Possible medicine name: Crocin 650. Expiry date: August 2026."))
        assertNull(VoiceCommandParser.parse("Warning! This medicine is expired. Do not use it."))
        assertNull(VoiceCommandParser.parse("The printed expiry date has not passed. Please confirm with a pharmacist."))
        assertNull(VoiceCommandParser.parse("I cannot read this safely. Turn the box or ask someone."))
        assertNull(VoiceCommandParser.parse(ResultMessages.STOPPED))
    }

    @Test
    fun emptyOrNoiseInputReturnsNull() {
        assertNull(VoiceCommandParser.parse(""))
        assertNull(VoiceCommandParser.parse("   "))
        assertNull(VoiceCommandParser.parse("..."))
        assertNull(VoiceCommandParser.parse("torch"))
        assertNull(VoiceCommandParser.parse("read please now"))
    }
}
