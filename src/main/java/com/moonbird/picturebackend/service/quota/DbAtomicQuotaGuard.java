package com.moonbird.picturebackend.service.quota;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Default space quota guard:
 * <ol>
 *   <li>Lock-free pre-check before COS upload to reject obviously full spaces early.</li>
 *   <li>Authoritative single-statement atomic conditional UPDATE with {@code version = version + 1}
 *       inside the short DB transaction (backed by DB CHECK constraints).</li>
 *   <li>Floor-guarded {@code GREATEST(0, ...)} release on delete.</li>
 * </ol>
 */
@Component
@RequiredArgsConstructor
public class DbAtomicQuotaGuard implements SpaceQuotaGuard {

    public static final String STRATEGY = "db-cas";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public String strategyName() {
        return STRATEGY;
    }

    @Override
    public QuotaReservation preCheckAndReserve(Long spaceId, long deltaCount, long estimatedDeltaSize) {
        if (spaceId == null) {
            return QuotaReservation.NONE;
        }
        SpaceSnapshot snapshot = loadSpaceSnapshot(spaceId);
        long safeDeltaCount = Math.max(0L, deltaCount);
        long projectedCount = snapshot.totalCount() + safeDeltaCount;
        long projectedSize = snapshot.totalSize() + estimatedDeltaSize;
        if (projectedCount > snapshot.maxCount() || projectedSize > snapshot.maxSize()) {
            throw new BusinessException(ErrorCode.SPACE_QUOTA_EXCEEDED, "空间额度不足");
        }
        return new QuotaReservation(spaceId, safeDeltaCount, estimatedDeltaSize, estimatedDeltaSize, STRATEGY, false);
    }

    @Override
    public void commitInTransaction(QuotaReservation reservation) {
        if (reservation == null || reservation.isEmpty()) {
            return;
        }
        long deltaCount = Math.max(0L, reservation.deltaCount());
        long deltaSize = reservation.actualDeltaSize();
        int updated = jdbcTemplate.update("""
                UPDATE core.space
                SET total_picture_count = total_picture_count + ?,
                    total_size_bytes    = GREATEST(0, total_size_bytes + ?),
                    version             = version + 1,
                    updated_at          = NOW()
                WHERE id = ?
                  AND deleted_at IS NULL
                  AND total_picture_count + ? <= max_picture_count
                  AND total_size_bytes + ? <= max_size_bytes
                """, deltaCount, deltaSize, reservation.spaceId(), deltaCount, deltaSize);
        if (updated != 1) {
            throw new BusinessException(ErrorCode.SPACE_QUOTA_EXCEEDED, "空间额度不足");
        }
    }

    @Override
    public void rollbackReservation(QuotaReservation reservation) {
        // DB-CAS holds no external pre-reservation state outside the short DB transaction.
    }

    @Override
    public void releaseOnDeleteInTransaction(Long spaceId, long picSize) {
        if (spaceId == null) {
            return;
        }
        long safeSize = Math.max(0L, picSize);
        int updated = jdbcTemplate.update("""
                UPDATE core.space
                SET total_size_bytes    = GREATEST(0, total_size_bytes - ?),
                    total_picture_count = GREATEST(0, total_picture_count - 1),
                    version             = version + 1,
                    updated_at          = NOW()
                WHERE id = ?
                  AND deleted_at IS NULL
                """, safeSize, spaceId);
        if (updated != 1) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "额度更新失败");
        }
    }

    SpaceSnapshot loadSpaceSnapshot(Long spaceId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT total_picture_count, max_picture_count, total_size_bytes, max_size_bytes
                FROM core.space
                WHERE id = ? AND deleted_at IS NULL
                """, spaceId);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "空间不存在");
        }
        Map<String, Object> row = rows.getFirst();
        return new SpaceSnapshot(
                ((Number) row.get("total_picture_count")).longValue(),
                ((Number) row.get("max_picture_count")).longValue(),
                ((Number) row.get("total_size_bytes")).longValue(),
                ((Number) row.get("max_size_bytes")).longValue()
        );
    }

    record SpaceSnapshot(long totalCount, long maxCount, long totalSize, long maxSize) {}
}
