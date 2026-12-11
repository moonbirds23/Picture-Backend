package com.moonbird.picturebackend.service.quota;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

/**
 * High-contention quota guard backed by Redis DB 0 Lua atomic pre-reservation.
 *
 * <p>Intercepts oversubscribed bursts BEFORE COS upload starts, while still relying on
 * {@link DbAtomicQuotaGuard#commitInTransaction} as the authoritative PostgreSQL truth source.
 * If Redis is unavailable, degrades safely to {@link DbAtomicQuotaGuard} (never fails open).</p>
 */
@Component
@Slf4j
public class RedisLuaQuotaGuard implements SpaceQuotaGuard {

    public static final String STRATEGY = "redis-lua";
    private static final String KEY_PREFIX = "quota:space:";

    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local initCount = tonumber(ARGV[1])
            local maxCount  = tonumber(ARGV[2])
            local initSize  = tonumber(ARGV[3])
            local maxSize   = tonumber(ARGV[4])
            local dCount    = tonumber(ARGV[5])
            local dSize     = tonumber(ARGV[6])
            local ttl       = tonumber(ARGV[7])

            if redis.call('EXISTS', key) == 0 then
                redis.call('HSET', key,
                    'usedCount', initCount,
                    'maxCount',  maxCount,
                    'usedSize',  initSize,
                    'maxSize',   maxSize)
            end

            local usedCount = tonumber(redis.call('HGET', key, 'usedCount') or initCount)
            local usedSize  = tonumber(redis.call('HGET', key, 'usedSize')  or initSize)
            local limCount  = tonumber(redis.call('HGET', key, 'maxCount')  or maxCount)
            local limSize   = tonumber(redis.call('HGET', key, 'maxSize')   or maxSize)

            if (usedCount + dCount > limCount) or (usedSize + dSize > limSize) then
                redis.call('EXPIRE', key, ttl)
                return 0
            end

            redis.call('HSET', key,
                'usedCount', math.max(0, usedCount + dCount),
                'usedSize',  math.max(0, usedSize + dSize))
            redis.call('EXPIRE', key, ttl)
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            local key    = KEYS[1]
            local dCount = tonumber(ARGV[1])
            local dSize  = tonumber(ARGV[2])
            local ttl    = tonumber(ARGV[3])

            if redis.call('EXISTS', key) == 0 then
                return 0
            end

            local usedCount = tonumber(redis.call('HGET', key, 'usedCount') or 0)
            local usedSize  = tonumber(redis.call('HGET', key, 'usedSize')  or 0)
            redis.call('HSET', key,
                'usedCount', math.max(0, usedCount - dCount),
                'usedSize',  math.max(0, usedSize - dSize))
            redis.call('EXPIRE', key, ttl)
            return 1
            """, Long.class);

    private final DbAtomicQuotaGuard dbGuard;
    private final SpaceQuotaProperties properties;
    private final StringRedisTemplate redisTemplate;

    public RedisLuaQuotaGuard(DbAtomicQuotaGuard dbGuard,
                              SpaceQuotaProperties properties,
                              @Autowired(required = false) StringRedisTemplate redisTemplate) {
        this.dbGuard = dbGuard;
        this.properties = properties;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public String strategyName() {
        return STRATEGY;
    }

    @Override
    public QuotaReservation preCheckAndReserve(Long spaceId, long deltaCount, long estimatedDeltaSize) {
        if (spaceId == null) {
            return QuotaReservation.NONE;
        }
        if (redisTemplate == null) {
            return dbGuard.preCheckAndReserve(spaceId, deltaCount, estimatedDeltaSize);
        }
        DbAtomicQuotaGuard.SpaceSnapshot snapshot = dbGuard.loadSpaceSnapshot(spaceId);
        long safeDeltaCount = Math.max(0L, deltaCount);
        long ttl = Math.max(10L, properties.getRedisTtlSeconds());
        try {
            Long allowed = redisTemplate.execute(
                    RESERVE_SCRIPT,
                    List.of(key(spaceId)),
                    String.valueOf(snapshot.totalCount()),
                    String.valueOf(snapshot.maxCount()),
                    String.valueOf(snapshot.totalSize()),
                    String.valueOf(snapshot.maxSize()),
                    String.valueOf(safeDeltaCount),
                    String.valueOf(estimatedDeltaSize),
                    String.valueOf(ttl));
            if (allowed == null || allowed != 1L) {
                throw new BusinessException(ErrorCode.SPACE_QUOTA_EXCEEDED, "空间额度不足");
            }
            return new QuotaReservation(spaceId, safeDeltaCount, estimatedDeltaSize, estimatedDeltaSize, STRATEGY, true);
        } catch (BusinessException quotaExceeded) {
            throw quotaExceeded;
        } catch (RuntimeException redisFailure) {
            log.warn("Redis Lua quota pre-reserve unavailable for spaceId={}, falling back to DB CAS: {}",
                    spaceId, redisFailure.getClass().getSimpleName());
            return dbGuard.preCheckAndReserve(spaceId, safeDeltaCount, estimatedDeltaSize);
        }
    }

    @Override
    public void commitInTransaction(QuotaReservation reservation) {
        dbGuard.commitInTransaction(reservation);
        if (reservation != null && reservation.redisReserved() && redisTemplate != null) {
            long sizeDiff = reservation.actualDeltaSize() - reservation.reservedDeltaSize();
            if (sizeDiff != 0L) {
                afterCommit(() -> adjustQuietly(reservation.spaceId(), 0L, -sizeDiff));
            }
        }
    }

    @Override
    public void rollbackReservation(QuotaReservation reservation) {
        if (reservation == null || reservation.isEmpty() || !reservation.redisReserved() || redisTemplate == null) {
            return;
        }
        adjustQuietly(reservation.spaceId(), reservation.deltaCount(), reservation.reservedDeltaSize());
    }

    @Override
    public void releaseOnDeleteInTransaction(Long spaceId, long picSize) {
        dbGuard.releaseOnDeleteInTransaction(spaceId, picSize);
        if (spaceId != null && redisTemplate != null) {
            long safeSize = Math.max(0L, picSize);
            afterCommit(() -> adjustQuietly(spaceId, 1L, safeSize));
        }
    }

    public void evictSpaceKey(Long spaceId) {
        if (spaceId != null && redisTemplate != null) {
            try {
                redisTemplate.delete(key(spaceId));
            } catch (RuntimeException ignored) {
                // Best-effort cache eviction.
            }
        }
    }

    private void adjustQuietly(Long spaceId, long releaseCount, long releaseSize) {
        try {
            redisTemplate.execute(
                    RELEASE_SCRIPT,
                    List.of(key(spaceId)),
                    String.valueOf(releaseCount),
                    String.valueOf(releaseSize),
                    String.valueOf(Math.max(10L, properties.getRedisTtlSeconds())));
        } catch (RuntimeException failure) {
            log.warn("Redis Lua quota release failed for spaceId={}, evicting key to reconcile from DB", spaceId);
            evictSpaceKey(spaceId);
        }
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private static String key(Long spaceId) {
        return KEY_PREFIX + spaceId;
    }
}
