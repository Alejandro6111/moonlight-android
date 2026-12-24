package com.limelight.cwt;

import java.util.Collections;
import java.util.List;

/** Answer to a request for the library of Centro Windows Total. */
public final class CwtLibraryResult {
    public final String etag;
    /** The library is still the one identified by the ETag that was sent, so there are no games here. */
    public final boolean notModified;
    public final List<CwtGame> games;
    /** Raw answer, to store it in the cache. */
    final String json;

    CwtLibraryResult(String etag, boolean notModified, List<CwtGame> games, String json) {
        this.etag = etag;
        this.notModified = notModified;
        this.games = Collections.unmodifiableList(games);
        this.json = json;
    }
}
