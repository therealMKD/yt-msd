// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// What the app decides about a car, checked on this machine: which device is the car, what its arrival means
// for the playing, and what the Settings page says about the setting. All three are answers the app has to give
// in the moment a car comes up, with no screen looking on and no way to ask a person - so they are checked here
// as plain answers, and the phone's Bluetooth is left being read where it is read.
package mkd.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAutoPlayTest {

    /** A head unit that says what the Bluetooth specification says a car's audio says. */
    private val car = CarDevice("11:22:33:44:55:66", "Front Room", CarAutoPlay.MAJOR_AUDIO_VIDEO, CarAutoPlay.AUDIO_VIDEO_CAR_AUDIO)

    /** Earbuds: the same major class, and nothing that says car about them. */
    private val earbuds = CarDevice("AA:BB:CC:DD:EE:FF", "Buds", CarAutoPlay.MAJOR_AUDIO_VIDEO, 1024)

    /** A hands-free kit that carries its music as a call, and so names itself under the phone class. */
    private val kit = CarDevice("99:88:77:66:55:44", "Kit", 512, 516)

    @Test
    fun `a car is the device that says it is car audio, and earbuds are not`() {
        assertTrue("the head unit is car audio", CarAutoPlay.isCarAudio(car, CarAutoPlay.ANY_CAR))
        assertFalse("earbuds are not a car", CarAutoPlay.isCarAudio(earbuds, CarAutoPlay.ANY_CAR))
        assertFalse("a phone-class kit is not a car this phone guesses at", CarAutoPlay.isCarAudio(kit, CarAutoPlay.ANY_CAR))
    }

    @Test
    fun `the car a person picked is the only car the phone waits for`() {
        // The class of device is the answer of a phone that has never been told which of its devices is its car.
        // A person who has picked one is not answered by any other device, however it advertises itself: the row
        // they pressed is the car they meant, and "Any car audio" is the row for a person who did not mean one.
        assertTrue(CarAutoPlay.isCarAudio(earbuds, earbuds.address))
        assertTrue(CarAutoPlay.isCarAudio(kit, kit.address))
        assertFalse("a second car audio device is not the car they picked", CarAutoPlay.isCarAudio(car, earbuds.address))
    }

    @Test
    fun `a picked address is matched exactly and its own device is always a car`() {
        assertTrue(CarAutoPlay.isCarAudio(car, car.address))
        assertFalse(CarAutoPlay.isCarAudio(car, "11:22:33:44:55:67"))
        assertFalse(CarAutoPlay.isCarAudio(earbuds, car.address))
    }

    @Test
    fun `sound already playing is left to the phone, and every other case is a start`() {
        // The order the starts are in is the order a person would name them: the track on hold, then the list
        // the session was walking, then the chain they last played from.
        assertEquals(CarMove.KEEP_PLAYING, CarAutoPlay.decide(makingSound = true, standingOnTrack = true, queueSize = 3))
        assertEquals(CarMove.KEEP_PLAYING, CarAutoPlay.decide(makingSound = true, standingOnTrack = false, queueSize = 0))
        assertEquals(CarMove.RESUME_STANDING, CarAutoPlay.decide(makingSound = false, standingOnTrack = true, queueSize = 0))
        assertEquals(CarMove.CONTINUE_QUEUE, CarAutoPlay.decide(makingSound = false, standingOnTrack = false, queueSize = 1))
        assertEquals(CarMove.START_CHAIN, CarAutoPlay.decide(makingSound = false, standingOnTrack = false, queueSize = 0))
    }

    @Test
    fun `the line under the switch says which car the phone waits for, and whether it can hear it`() {
        assertEquals("off - the car starts nothing", CarAutoPlay.settingsWords(on = false, deviceName = "", permitted = true))
        // A switch standing on a listener the phone will not let the app make is a switch lying about the car.
        assertEquals(
            "on - needs the Bluetooth permission to hear the car",
            CarAutoPlay.settingsWords(on = true, deviceName = "Front Room", permitted = false),
        )
        // And the line says what the drive does with the square, because that is the thing a person is trusting
        // when they hand the phone to a car: a folder left "stop after current" on must not go silent half way
        // into the drive.
        val drive = "It starts in shuffle order, and plays through whatever \"stop after current\" is set to."
        assertEquals(
            "on - waiting for a car to connect. $drive",
            CarAutoPlay.settingsWords(on = true, deviceName = "", permitted = true),
        )
        assertEquals(
            "on - waiting for Front Room. $drive",
            CarAutoPlay.settingsWords(on = true, deviceName = "Front Room", permitted = true),
        )
    }

    @Test
    fun `the picking rows say which one is standing`() {
        assertEquals("Any car audio", CarAutoPlay.anyCarWords(chosen = false))
        assertEquals("Any car audio - this one", CarAutoPlay.anyCarWords(chosen = true))
        assertEquals("Front Room", CarAutoPlay.deviceWords("Front Room", chosen = false))
        assertEquals("Front Room - this one", CarAutoPlay.deviceWords("Front Room", chosen = true))
    }

    @Test
    fun `the words the car leaves on the player line name what happened`() {
        assertTrue(CarAutoPlay.startedWords.contains("shuffle"))
        assertTrue(CarAutoPlay.nothingForCarWords.contains("no music"));
    }
}
