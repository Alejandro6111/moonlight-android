package com.limelight.cwt;

import com.limelight.cwt.CwtGridContent.EmptyState;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class CwtGridContentTest {
    private static final List<String> APPS = Arrays.asList("Desktop", "Steam");
    private static final List<String> GAMES = Arrays.asList("Balatro", "Hades");
    private static final List<String> NONE = Collections.emptyList();

    @Test
    public void startsWithTheAppsAndASingleTile() {
        assertEquals(Arrays.asList("Desktop", "Steam", "CWT"), CwtGridContent.select(false, APPS, "CWT", GAMES));
        // The tile doesn't depend on the games, which may be loading or hidden by the filter
        assertEquals(Arrays.asList("Desktop", "Steam", "CWT"), CwtGridContent.select(false, APPS, "CWT", NONE));
        assertEquals(Collections.singletonList("CWT"), CwtGridContent.select(false, NONE, "CWT", GAMES));
    }

    @Test
    public void hasNoTileIfThePcIsNotLinked() {
        assertEquals(APPS, CwtGridContent.select(false, APPS, null, NONE));
    }

    @Test
    public void theLibraryOnlyHasGames() {
        assertEquals(GAMES, CwtGridContent.select(true, APPS, "CWT", GAMES));
        assertEquals(NONE, CwtGridContent.select(true, APPS, "CWT", NONE));
    }

    @Test
    public void doesNotModifyTheApps() {
        CwtGridContent.select(false, APPS, "CWT", GAMES);
        assertEquals(Arrays.asList("Desktop", "Steam"), APPS);
    }

    @Test
    public void theInitialViewNeverHasAnEmptyState() {
        assertSame(EmptyState.NONE, CwtGridContent.getEmptyState(false, false, 0, 0));
        assertSame(EmptyState.NONE, CwtGridContent.getEmptyState(false, true, 0, 0));
        assertSame(EmptyState.NONE, CwtGridContent.getEmptyState(false, true, 42, 0));
    }

    @Test
    public void explainsWhyTheLibraryIsEmpty() {
        assertSame(EmptyState.LOADING, CwtGridContent.getEmptyState(true, false, 0, 0));
        assertSame(EmptyState.NO_GAMES, CwtGridContent.getEmptyState(true, true, 0, 0));
        assertSame(EmptyState.NO_MATCHES, CwtGridContent.getEmptyState(true, true, 42, 0));
        // Games from the cache, while they're refreshed
        assertSame(EmptyState.NO_MATCHES, CwtGridContent.getEmptyState(true, false, 42, 0));
        assertSame(EmptyState.NONE, CwtGridContent.getEmptyState(true, false, 42, 3));
        assertSame(EmptyState.NONE, CwtGridContent.getEmptyState(true, true, 42, 42));
    }
}
