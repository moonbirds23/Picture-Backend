package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

@Service
public class ContentModerationServiceImpl implements ContentModerationService {
    private final List<ModerationProvider> providers;
    private final ContentSafetyProperties properties;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public ContentModerationServiceImpl(List<ModerationProvider> providers,
                                        ContentSafetyProperties properties,
                                        JdbcTemplate jdbcTemplate) {
        this(providers, properties, jdbcTemplate, null);
    }

    @Autowired
    public ContentModerationServiceImpl(List<ModerationProvider> providers,
                                        ContentSafetyProperties properties,
                                        JdbcTemplate jdbcTemplate,
                                        TransactionTemplate transactionTemplate) {
        this.providers = providers;
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public ModerationAssessment assess(ModerationRequest request) {
        ModerationResult cached = findCachedPass(request);
        if (cached != null) {
            return new ModerationAssessment(cached, policyVersion(), true);
        }
        if (!properties.isEnabled()) {
            return new ModerationAssessment(configurationFailure(request), policyVersion(), false);
        }
        ModerationProvider provider = providers.stream()
                .filter(candidate -> candidate.supports(request.scene().contentKind()))
                .findFirst().orElse(null);
        ModerationResult result = provider == null
                ? configurationFailure(request)
                : provider.moderate(request);
        return new ModerationAssessment(result, policyVersion(), false);
    }

    @Override
    public ModerationAssessment assessAndRecord(ModerationRequest request) {
        // Execute remote TMS/IMS HTTP call OUTSIDE any DB transaction so HikariCP connections
        // are never pinned during slow external provider requests.
        ModerationAssessment assessment = assess(request);
        inShortTransaction(() -> {
            appendFact(request, assessment);
            if (request.pictureId() != null) {
                updateSnapshot(request.pictureId(), request.resourceVersion(), assessment);
            }
            return null;
        });
        return assessment;
    }

    @Override
    public ModerationAssessment assessTextIdempotent(ModerationRequest request, String idempotencyKey) {
        if (request.scene() != ModerationScene.AI_PROMPT || idempotencyKey == null
                || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("A valid text moderation idempotency key is required");
        }
        String requestHash = sha256(request.scene() + ":" + request.subjectRef() + ":" + request.contentSha256());
        ModerationAssessment replayed = inShortTransaction(() -> {
            jdbcTemplate.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",
                    "moderation:" + request.actorUserId() + ":" + idempotencyKey);
            List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                    SELECT operation, actor_user_id, request_hash, resource_id, status, expires_at
                      FROM core.internal_idempotency WHERE idempotency_key=?
                    """, idempotencyKey);
            if (!existing.isEmpty()) {
                Map<String, Object> row = existing.getFirst();
                String status = (String) row.get("status");
                Timestamp expiresAt = (Timestamp) row.get("expires_at");
                if (!"PROCESSING".equals(status) && expiresAt != null && expiresAt.toInstant().isBefore(Instant.now())) {
                    jdbcTemplate.update("DELETE FROM core.internal_idempotency WHERE idempotency_key=? AND status<>'PROCESSING'",
                            idempotencyKey);
                } else {
                    boolean same = "MODERATE_TEXT".equals(row.get("operation"))
                            && requestHash.equals(row.get("request_hash"))
                            && Long.toString(request.actorUserId()).equals(String.valueOf(row.get("actor_user_id")));
                    if (!same) throw new BusinessException(ErrorCode.CONFLICT_ERROR,
                            "同一幂等键不能用于不同内容审核请求");
                    if (!"SUCCEEDED".equals(status) || row.get("resource_id") == null) {
                        throw new BusinessException(ErrorCode.CONFLICT_ERROR, "内容审核请求正在处理中");
                    }
                    return loadAssessment(((Number) row.get("resource_id")).longValue());
                }
            }
            jdbcTemplate.update("""
                    INSERT INTO core.internal_idempotency
                        (idempotency_key, operation, actor_user_id, request_hash, status, expires_at)
                    VALUES (?, 'MODERATE_TEXT', ?, ?, 'PROCESSING', CURRENT_TIMESTAMP + INTERVAL '1 day')
                    """, idempotencyKey, request.actorUserId(), requestHash);
            return null;
        });
        if (replayed != null) {
            return replayed;
        }
        try {
            // Remote TMS call runs outside DB transaction and advisory lock.
            ModerationAssessment assessment = assess(request);
            inShortTransaction(() -> {
                Long factId = appendFact(request, assessment);
                jdbcTemplate.update("""
                        UPDATE core.internal_idempotency SET resource_id=?, status='SUCCEEDED'
                         WHERE idempotency_key=? AND status='PROCESSING'
                        """, factId, idempotencyKey);
                return null;
            });
            return assessment;
        } catch (RuntimeException failure) {
            inShortTransaction(() -> {
                jdbcTemplate.update("""
                        DELETE FROM core.internal_idempotency
                         WHERE idempotency_key=? AND status='PROCESSING'
                        """, idempotencyKey);
                return null;
            });
            throw failure;
        }
    }
    @Override
    @Transactional
    public void bindPictureFact(ModerationRequest request, long pictureId, long resourceVersion,
                                ModerationAssessment assessment) {
        if (request.pictureId() != null || request.scene().contentKind() != ModerationScene.ContentKind.IMAGE) {
            throw new IllegalArgumentException("Only an unbound image assessment can be bound to a picture");
        }
        ModerationRequest bound = new ModerationRequest(request.actorUserId(), request.scene(),
                Long.toString(pictureId), pictureId, resourceVersion, request.contentSha256(),
                request.mediaType(), request.payload());
        appendFact(bound, assessment);
        updateSnapshot(pictureId, resourceVersion, assessment);
    }

    @Override
    public String policyVersion() {
        return properties.getPolicyVersion();
    }

    private ModerationResult findCachedPass(ModerationRequest request) {
        Instant threshold = Instant.now().minus(properties.getPassCacheTtl());
        List<ModerationResult> matches = jdbcTemplate.query("""
                SELECT label, sub_label, score, provider, provider_request_id, biz_type, latency_ms, created_at
                  FROM core.content_moderation
                 WHERE actor_user_id=? AND content_sha256=? AND scene=? AND policy_version=?
                   AND decision='PASS' AND created_at>=?
                 ORDER BY created_at DESC, id DESC LIMIT 1
                """, (rs, row) -> new ModerationResult(ModerationDecision.PASS,
                rs.getString("label"), rs.getString("sub_label"),
                (Integer) rs.getObject("score"), rs.getString("provider"),
                rs.getString("provider_request_id"), rs.getString("biz_type"),
                rs.getLong("latency_ms"), null, rs.getTimestamp("created_at").toInstant()),
                request.actorUserId(), request.contentSha256(), request.scene().name(), policyVersion(),
                Timestamp.from(threshold));
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private Long appendFact(ModerationRequest request, ModerationAssessment assessment) {
        ModerationResult result = assessment.result();
        Object[] args = {
                request.actorUserId(),
                request.scene().contentKind() == ModerationScene.ContentKind.TEXT ? "AI_PROMPT" : "PICTURE",
                request.subjectRef(), request.pictureId(), request.resourceVersion(), request.contentSha256(),
                request.scene().name(), assessment.policyVersion(), result.decision().name(), result.label(),
                result.subLabel(), result.score(), result.provider(), result.providerRequestId(), result.bizType(),
                result.latencyMs(), result.errorCategory() == null ? null : result.errorCategory().name(),
                Timestamp.from(result.checkedAt())
        };
        return jdbcTemplate.queryForObject("""
                INSERT INTO core.content_moderation
                  (actor_user_id, subject_type, subject_ref, picture_id, resource_version,
                   content_sha256, scene, policy_version, decision, label, sub_label, score,
                   provider, provider_request_id, biz_type, latency_ms, error_category, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
                """, args, Long.class);
    }

    private ModerationAssessment loadAssessment(long factId) {
        return jdbcTemplate.queryForObject("""
                SELECT decision,label,sub_label,score,provider,provider_request_id,biz_type,
                       latency_ms,error_category,created_at,policy_version
                  FROM core.content_moderation WHERE id=?
                """, (rs, row) -> {
            ModerationDecision decision = ModerationDecision.valueOf(rs.getString("decision"));
            String error = rs.getString("error_category");
            ModerationResult result = new ModerationResult(decision, rs.getString("label"),
                    rs.getString("sub_label"), (Integer) rs.getObject("score"), rs.getString("provider"),
                    rs.getString("provider_request_id"), rs.getString("biz_type"), rs.getLong("latency_ms"),
                    error == null ? null : ModerationErrorCategory.valueOf(error),
                    rs.getTimestamp("created_at").toInstant());
            return new ModerationAssessment(result, rs.getString("policy_version"), true);
        }, factId);
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private void updateSnapshot(long pictureId, long resourceVersion, ModerationAssessment assessment) {
        int changed = jdbcTemplate.update("""
                UPDATE core.picture
                   SET moderation_state=?, moderated_resource_version=?, moderation_policy_version=?, moderated_at=?
                 WHERE id=? AND resource_version=? AND deleted_at IS NULL
                """, assessment.result().decision().name(), resourceVersion, assessment.policyVersion(),
                Timestamp.from(assessment.result().checkedAt()), pictureId, resourceVersion);
        if (changed != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "图片内容已变更，请重新提交审核");
        }
    }

    private <T> T inShortTransaction(java.util.function.Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private ModerationResult configurationFailure(ModerationRequest request) {
        String provider = request.scene().contentKind() == ModerationScene.ContentKind.TEXT
                ? "TENCENT_TMS" : "TENCENT_IMS";
        return TencentModerationResponseMapper.failure(provider, null,
                ModerationErrorCategory.CONFIGURATION, 0, Instant.now());
    }
}
