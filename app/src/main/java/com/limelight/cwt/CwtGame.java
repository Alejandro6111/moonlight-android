package com.limelight.cwt;

/** Game from the library of Centro Windows Total. */
public final class CwtGame {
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

    public CwtGame(long id, String name, String sortName, String source, boolean installed, boolean favorite,
                   long playtimeMs, long lastPlayedMs, boolean hasCover) {
        this.id = id;
        this.name = name;
        this.sortName = sortName;
        this.source = source;
        this.installed = installed;
        this.favorite = favorite;
        this.playtimeMs = playtimeMs;
        this.lastPlayedMs = lastPlayedMs;
        this.hasCover = hasCover;
    }
}
