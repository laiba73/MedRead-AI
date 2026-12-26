package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun requiredCoreCommandsAreMatched() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Scan"))
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Read"))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("Repeat"))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("Torch on"))
        assertEquals(VoiceCommand.TORCH_OFF, VoiceCommandParser.parse("Torch off"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("Stop"))
    }

    @Test
    fun caseSpacingAndPunctuationAreNormalised() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("  sCaN!  "))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("Repeat."))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("TORCH   ON."))
        assertEquals(VoiceCommand.TORCH_OFF, VoiceCommandParser.parse("torch off!"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("STOP!!!"))
    }

    @Test
    fun politeAndNaturalVariantsAreAccepted() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("read the medicine box"))
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("Please scan the box"))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("say that again, please"))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("turn flashlight on"))
        assertEquals(VoiceCommand.TORCH_OFF, VoiceCommandParser.parse("turn the torch off"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("stop scanning"))
    }

    @Test
    fun optionalWakeWordIsStripped() {
        assertEquals(VoiceCommand.SCAN, VoiceCommandParser.parse("MedRead scan"))
        assertEquals(VoiceCommand.REPEAT, VoiceCommandParser.parse("Hey MedRead, repeat"))
        assertEquals(VoiceCommand.TORCH_ON, VoiceCommandParser.parse("Med Read turn on torch"))
        assertEquals(VoiceCommand.STOP, VoiceCommandParser.parse("Hey Med Read, please stop"))
        assertNull(VoiceCommandParser.parse("MedRead"))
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
    fun appSpeechOutputNeverTriggersACommand() {
        assertNull(VoiceCommandParser.parse("Scanning"))
        assertNull(VoiceCommandParser.parse("Possible medicine name: Crocin 650. Expiry date: August 2026."))
        assertNull(VoiceCommandParser.parse("Warning! This medicine is expired. Do not use it."))
        assertNull(VoiceCommandParser.parse("The printed expiry date has not passed. Please confirm with a pharmacist."))
        assertNull(VoiceCommandParser.parse("I cannot read this safely. Turn the box or ask someone."))
        assertNull(VoiceCommandParser.parse("Stopped. Tap the screen or say Scan."))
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
