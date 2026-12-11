package com.moonbird.picturebackend.cache;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.moonbird.picturebackend.model.vo.PictureVO;

import java.time.Instant;
import java.util.List;

/**
 * Strongly-typed public gallery page payload for Jackson serialization without generic erasure.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PublicPicturePageResult(
        List<PictureVO> records,
        long page,
        long pageSize,
        long total,
        Instant nextCursorCreatedAt,
        Long nextCursorId,
        boolean hasMore
) {
    @JsonIgnore
    public boolean isEmpty() {
        return records == null || records.isEmpty();
    }
}
