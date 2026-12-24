package com.limelight.cwt;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CwtBitrateGuardTest {
    private static final int NOT_SAVED = 0;

    @Test
    public void restoresTheBitrateOfTheUserAfterAReset() {
        // Default of 1080p at 90 FPS
        assertTrue(CwtBitrateGuard.shouldRestore(60000, 24000));
        // The default may also be higher
        assertTrue(CwtBitrateGuard.shouldRestore(60000, 80000));
        assertTrue(CwtBitrateGuard.shouldRestore(500, 24000));
        assertTrue(CwtBitrateGuard.shouldRestore(60000, NOT_SAVED));
    }

    @Test
    public void doesNothingIfTheBitrateDidNotChange() {
        assertFalse(CwtBitrateGuard.shouldRestore(60000, 60000));
        assertFalse(CwtBitrateGuard.shouldRestore(NOT_SAVED, NOT_SAVED));
    }

    @Test
    public void respectsTheDefaultIfThereWasNoSavedBitrate() {
        assertFalse(CwtBitrateGuard.shouldRestore(NOT_SAVED, 24000));
        assertFalse(CwtBitrateGuard.shouldRestore(-1, 24000));
    }

    @Test
    public void keepsTheLastBitrateChosenWithTheSlider() {
        // 60 Mbps are changed to 35 with the slider, which isn't followed by any restoration, so 35
        // is the saved value when the resolution is changed later
        int saved = 35000;
        assertTrue(CwtBitrateGuard.shouldRestore(saved, 24000));
        assertFalse(CwtBitrateGuard.shouldRestore(saved, saved));
    }

    @Test
    public void formatsMbps() {
        assertEquals("60 Mbps", CwtBitrateGuard.formatMbps(60000, "Mbps"));
        assertEquals("24.5 Mbps", CwtBitrateGuard.formatMbps(24500, "Mbps"));
        assertEquals("0.5 Mbps", CwtBitrateGuard.formatMbps(500, "Mbps"));
        assertEquals("1 Mbps", CwtBitrateGuard.formatMbps(1000, "Mbps"));
        assertEquals("150 Mbps", CwtBitrateGuard.formatMbps(150000, "Mbps"));
    }

    @Test
    public void roundsMbpsToOneDecimal() {
        assertEquals("24.3 Mbps", CwtBitrateGuard.formatMbps(24250, "Mbps"));
        assertEquals("24.2 Mbps", CwtBitrateGuard.formatMbps(24249, "Mbps"));
        assertEquals("25 Mbps", CwtBitrateGuard.formatMbps(24950, "Mbps"));
    }

    @Test
    public void putsTheBitrateBeforeTheOriginalSummary() {
        assertEquals("60 Mbps · Better quality.", CwtBitrateGuard.formatSummary(60000, "Mbps", "Better quality."));
        assertEquals("24.5 Mbps", CwtBitrateGuard.formatSummary(24500, "Mbps", null));
        assertEquals("24.5 Mbps", CwtBitrateGuard.formatSummary(24500, "Mbps", ""));
    }
}
