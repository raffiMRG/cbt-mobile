package com.example.cbt_mobile.proctoring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureProfileTest {
    @Test fun galleryProfileIsLowBandwidth() {
        val profile = CaptureProfile.from("gallery-low")
        assertEquals(320, profile.width)
        assertTrue(profile.fps <= 5)
        assertTrue(profile.maxBitrateBps <= 200_000)
    }

    @Test fun focusProfileIsHigherThanGallery() {
        val gallery = CaptureProfile.from("gallery-low")
        val focus = CaptureProfile.from("focus")
        assertTrue(focus.width > gallery.width)
        assertTrue(focus.maxBitrateBps > gallery.maxBitrateBps)
    }

    @Test fun pausedProfileStopsCapture() {
        assertEquals(0, CaptureProfile.from("paused").fps)
    }
}
