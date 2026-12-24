package com.limelight.cwt;

/** Plain copy of the video stats of a period, handed over to the metrics background thread. */
public final class CwtMetricsSnapshot {
    public long elapsedMs;
    public long decoderTimeMs;
    public long totalTimeMs;
    public int totalFrames;
    public int framesReceived;
    public int framesRendered;
    public int framesLost;
    public int lossEvents;
    /** Host processing latencies, in tenths of a millisecond. */
    public int minHostLatency;
    public int maxHostLatency;
    public int totalHostLatency;
    public int hostLatencyFrames;
    /** As returned by MoonBridge.getEstimatedRttInfo(): RTT in the high half, variance in the low one. */
    public long rttInfo;
}
