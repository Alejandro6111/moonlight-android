package com.limelight.cwt;

import java.util.List;
import java.util.Locale;

/** Decisions about the library of Centro Windows Total that don't depend on Android. */
public final class CwtLibraryHelper {
    // Same tokens as parece_virtual() in src/core/util/monitores.cpp of Centro Windows Total
    private static final String[] VIRTUAL_MONITOR_TOKENS = {
            "virtual", "vdd", "idd", "mtt", "sunshine", "moonlight", "parsec", "apollo", "suda", "headless", "indirect"
    };
    // Windows truncates NetBIOS names, which is what Centro Windows Total reports
    private static final int MAX_NETBIOS_NAME_LENGTH = 15;

    // Ratings are in tenths of a star
    private static final int HALF_STAR = 5;
    static final int RATING_CHOICE_COUNT = 11;

    private CwtLibraryHelper() {}

    /** Installed games only: favorites first and then alphabetically, so that tiles keep their place. */
    public static List<CwtGame> filterAndSortInstalled(List<CwtGame> games) {
        return CwtLibraryFilter.DEFAULT.apply(games);
    }

    /** Returns the virtual monitor streamed by Sunshine, or null to let the PC decide. */
    public static CwtMonitor selectStreamMonitor(List<CwtMonitor> monitors) {
        for (CwtMonitor monitor : monitors) {
            if (isVirtual(monitor)) {
                return monitor;
            }
        }
        return null;
    }

    private static boolean isVirtual(CwtMonitor monitor) {
        if (monitor.virtualMonitor != null) {
            return monitor.virtualMonitor;
        }

        // Older PCs don't report it, so guess from the name
        String name = monitor.name.toLowerCase(Locale.ROOT);
        for (String token : VIRTUAL_MONITOR_TOKENS) {
            if (name.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Position of a rating in a list with "no rating" followed by half stars from 0.5 to 5, or -1
     * if it isn't there, because the PC also allows other ratings.
     */
    static int ratingToChoice(int rating) {
        if (rating < 0) {
            return 0;
        }
        return rating > 0 && rating % HALF_STAR == 0 ? rating / HALF_STAR : -1;
    }

    static int choiceToRating(int choice) {
        return choice == 0 ? CwtGame.NO_RATING : choice * HALF_STAR;
    }

    /**
     * Whether the PC linked with Centro Windows Total is the given Sunshine PC. Otherwise a game
     * would be launched on one PC while streaming another.
     *
     * @param addresses known addresses of the Sunshine PC, which may be null
     */
    static boolean isSamePc(String linkedHost, String linkedName, String computerName, String... addresses) {
        for (String address : addresses) {
            if (!linkedHost.isEmpty() && linkedHost.equals(address)) {
                return true;
            }
        }
        if (linkedName.isEmpty() || computerName == null) {
            return false;
        }
        return linkedName.equalsIgnoreCase(computerName) ||
                (linkedName.length() == MAX_NETBIOS_NAME_LENGTH &&
                        computerName.regionMatches(true, 0, linkedName, 0, MAX_NETBIOS_NAME_LENGTH));
    }
}
