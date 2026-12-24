package com.limelight.cwt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the app grid contains: the apps from Sunshine with a tile that opens the library, or only
 * the games of the library. Independent of Android.
 */
public final class CwtGridContent {
    /** Why the grid of the library is empty. */
    public enum EmptyState {
        NONE,
        LOADING,
        NO_GAMES,
        NO_MATCHES
    }

    private CwtGridContent() {}

    /**
     * @param sunshineApps visible apps from Sunshine, in order
     * @param libraryTile tile that opens the library, or null if the PC isn't linked
     * @param games games that match the filter, in order
     */
    public static <T> List<T> select(boolean libraryOpen, List<T> sunshineApps, T libraryTile, List<T> games) {
        if (libraryOpen) {
            return Collections.unmodifiableList(games);
        }
        List<T> items = new ArrayList<>(sunshineApps);
        if (libraryTile != null) {
            items.add(libraryTile);
        }
        return items;
    }

    /** @param loaded whether the library was already requested to the PC, successfully or not */
    public static EmptyState getEmptyState(boolean libraryOpen, boolean loaded, int gameCount, int visibleGameCount) {
        if (!libraryOpen || visibleGameCount > 0) {
            return EmptyState.NONE;
        }
        if (gameCount > 0) {
            // Only the filter can hide games
            return EmptyState.NO_MATCHES;
        }
        return loaded ? EmptyState.NO_GAMES : EmptyState.LOADING;
    }
}
