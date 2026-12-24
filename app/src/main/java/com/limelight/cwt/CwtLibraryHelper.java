package com.limelight.cwt;

import java.util.ArrayList;
import java.util.Collections;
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

    private CwtLibraryHelper() {}

    /** Installed games only: favorites first and then alphabetically, so that tiles keep their place. */
    public static List<CwtGame> filterAndSortInstalled(List<CwtGame> games) {
        List<CwtGame> installed = new ArrayList<>();
        for (CwtGame game : games) {
            if (game.installed) {
                installed.add(game);
            }
        }
        Collections.sort(installed, (lhs, rhs) -> {
            if (lhs.favorite != rhs.favorite) {
                return lhs.favorite ? -1 : 1;
            }
            int order = sortKey(lhs).compareToIgnoreCase(sortKey(rhs));
            return order != 0 ? order : Long.compare(lhs.id, rhs.id);
        });
        return installed;
    }

    private static String sortKey(CwtGame game) {
        return game.sortName.isEmpty() ? game.name : game.sortName;
    }

    /** Returns the virtual monitor streamed by Sunshine, or null to let the PC decide. */
    public static CwtMonitor selectStreamMonitor(List<CwtMonitor> monitors) {
        for (CwtMonitor monitor : monitors) {
            String name = monitor.name.toLowerCase(Locale.ROOT);
            for (String token : VIRTUAL_MONITOR_TOKENS) {
                if (name.contains(token)) {
                    return monitor;
                }
            }
        }
        return null;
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
