package com.moonbird.picturebackend.service.quota;

/**
 * Strategy abstraction for high-concurrency space quota protection.
 *
 * <p>Implementations keep slow COS uploads outside DB locks/transactions while guaranteeing zero
 * quota oversell and zero negative counts on concurrent uploads and deletions.</p>
 */
public interface SpaceQuotaGuard {

    String strategyName();

    /**
     * Fast-fail pre-check (and optional Redis atomic pre-reservation) executed BEFORE uploading to COS.
     */
    QuotaReservation preCheckAndReserve(Long spaceId, long deltaCount, long estimatedDeltaSize);

    /**
     * Authoritative atomic conditional DB update executed inside the short DB write transaction.
     */
    void commitInTransaction(QuotaReservation reservation);

    /**
     * Releases any pre-reserved quota when COS upload fails, hash dedupe hits, or DB commit rolls back.
     */
    void rollbackReservation(QuotaReservation reservation);

    /**
     * Safely releases space quota inside the delete transaction after a picture row is soft-deleted.
     */
    void releaseOnDeleteInTransaction(Long spaceId, long picSize);
}
