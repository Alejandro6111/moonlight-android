package com.limelight.cwt;

/** Game from the library of Centro Windows Total. */
public final class CwtGame {
    public static final int NO_RATING = -1;
    public static final int NO_COMPLETION = -1;

    public final long id;
    public final String name;
    public final String sortName;
    public final String source;
    public final boolean installed;
    public final boolean favorite;
    public final long playtimeMs;
    /** 0 if it was never played. */
    public final long lastPlayedMs;
    public final boolean hasCover;
    /** Tenths of a star, from 0 to 50, or NO_RATING. */
    public final int rating;
    /** 0 if it's unknown. */
    public final long addedMs;
    /** From 0 to 3, or NO_COMPLETION. */
    public final int completion;

    public CwtGame(long id, String name, String sortName, String source, boolean installed, boolean favorite,
                   long playtimeMs, long lastPlayedMs, boolean hasCover) {
        this(id, name, sortName, source, installed, favorite, playtimeMs, lastPlayedMs, hasCover,
                NO_RATING, 0L, NO_COMPLETION);
    }

    public CwtGame(long id, String name, String sortName, String source, boolean installed, boolean favorite,
                   long playtimeMs, long lastPlayedMs, boolean hasCover, int rating, long addedMs, int completion) {
        this.id = id;
        this.name = name;
        this.sortName = sortName;
        this.source = source;
        this.installed = installed;
        this.favorite = favorite;
        this.playtimeMs = playtimeMs;
        this.lastPlayedMs = lastPlayedMs;
        this.hasCover = hasCover;
        this.rating = rating;
        this.addedMs = addedMs;
        this.completion = completion;
    }
}
