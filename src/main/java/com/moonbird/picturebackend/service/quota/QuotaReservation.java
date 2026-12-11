package com.moonbird.picturebackend.service.quota;

/**
 * Tracks a pre-checked or pre-reserved space quota slice across the COS upload and DB commit phases.
 */
public record QuotaReservation(
        Long spaceId,
        long deltaCount,
        long reservedDeltaSize,
        long actualDeltaSize,
        String strategy,
        boolean redisReserved
) {
    public static final QuotaReservation NONE =
            new QuotaReservation(null, 0L, 0L, 0L, "none", false);

    public boolean isEmpty() {
        return spaceId == null;
    }

    public QuotaReservation withActualDeltaSize(long actualSize) {
        return new QuotaReservation(spaceId, deltaCount, reservedDeltaSize, actualSize, strategy, redisReserved);
    }
}
