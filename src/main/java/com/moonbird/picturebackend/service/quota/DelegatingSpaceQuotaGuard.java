package com.moonbird.picturebackend.service.quota;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

/**
 * Primary {@link SpaceQuotaGuard} delegating to either {@code db-cas} (default) or {@code redis-lua}
 * based on {@code app.quota.strategy}.
 */
@Service
@Primary
@RequiredArgsConstructor
public class DelegatingSpaceQuotaGuard implements SpaceQuotaGuard {

    private final SpaceQuotaProperties properties;
    private final DbAtomicQuotaGuard dbGuard;
    private final RedisLuaQuotaGuard redisLuaGuard;

    private SpaceQuotaGuard activeGuard() {
        return RedisLuaQuotaGuard.STRATEGY.equalsIgnoreCase(properties.getStrategy())
                ? redisLuaGuard
                : dbGuard;
    }

    @Override
    public String strategyName() {
        return activeGuard().strategyName();
    }

    @Override
    public QuotaReservation preCheckAndReserve(Long spaceId, long deltaCount, long estimatedDeltaSize) {
        return activeGuard().preCheckAndReserve(spaceId, deltaCount, estimatedDeltaSize);
    }

    @Override
    public void commitInTransaction(QuotaReservation reservation) {
        if (reservation != null && RedisLuaQuotaGuard.STRATEGY.equals(reservation.strategy())) {
            redisLuaGuard.commitInTransaction(reservation);
            return;
        }
        dbGuard.commitInTransaction(reservation);
    }

    @Override
    public void rollbackReservation(QuotaReservation reservation) {
        if (reservation != null && RedisLuaQuotaGuard.STRATEGY.equals(reservation.strategy())) {
            redisLuaGuard.rollbackReservation(reservation);
            return;
        }
        dbGuard.rollbackReservation(reservation);
    }

    @Override
    public void releaseOnDeleteInTransaction(Long spaceId, long picSize) {
        activeGuard().releaseOnDeleteInTransaction(spaceId, picSize);
    }
}
