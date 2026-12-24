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
    /** Whether the PC says that it's virtual, or null if the PC is too old to tell. */
    public final Boolean virtualMonitor;

    public CwtMonitor(String id, int number, String name, int width, int height, int hz, boolean primary) {
        this(id, number, name, width, height, hz, primary, null);
    }

    public CwtMonitor(String id, int number, String name, int width, int height, int hz, boolean primary,
                      Boolean virtualMonitor) {
        this.id = id;
        this.number = number;
        this.name = name;
        this.width = width;
        this.height = height;
        this.hz = hz;
        this.primary = primary;
        this.virtualMonitor = virtualMonitor;
    }
}
