package com.darchan.lesson.check;

/**
 * Limits on the feedback of a check.
 *
 * @param maxItems  most feedback items in a result (errors first, then notes); the rest are counted as omitted
 * @param waveSteps steps in the waveform window of the first failure, the failing step included
 */
public record CheckOptions(int maxItems, int waveSteps) {

    public static final CheckOptions DEFAULT = new CheckOptions(20, 4);

    public CheckOptions {
        if (maxItems < 1 || waveSteps < 1) {
            throw new IllegalArgumentException("maxItems and waveSteps must be at least 1");
        }
    }
}
