package com.limelight.cwt;

/** Active monitor of the PC, as reported by Centro Windows Total. */
public final class CwtMonitor {
    /** Opaque. Only meant to be sent back in commands. */
    public final String id;
    public final int number;
    public final String name;
    public final int width;
    public final int height;
    public final int hz;
    public final boolean primary;

    public CwtMonitor(String id, int number, String name, int width, int height, int hz, boolean primary) {
        this.id = id;
        this.number = number;
        this.name = name;
        this.width = width;
        this.height = height;
        this.hz = hz;
        this.primary = primary;
    }
}
