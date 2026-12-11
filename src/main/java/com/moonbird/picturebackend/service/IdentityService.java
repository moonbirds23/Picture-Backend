package com.moonbird.picturebackend.service;

import cn.dev33.satoken.stp.StpUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.moonbird.picturebackend.cache.CacheInvalidationBus;
import com.moonbird.picturebackend.cache.CacheProperties;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.mapper.UserMapper;
import com.moonbird.picturebackend.model.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;

@Service
public class IdentityService {
    private final UserMapper users;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CacheInvalidationBus invalidationBus;
    private final Cache<Long, User> identityCache;

    public IdentityService(UserMapper users, JdbcTemplate jdbc, TransactionTemplate transactions) {
        this(users, jdbc, transactions, null, null);
    }

    @Autowired
    public IdentityService(UserMapper users,
                           JdbcTemplate jdbc,
                           TransactionTemplate transactions,
                           @Autowired(required = false) CacheProperties cacheProperties,
                           @Autowired(required = false) CacheInvalidationBus invalidationBus) {
        this.users = users;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.invalidationBus = invalidationBus;
        long ttl = cacheProperties == null ? 0L : cacheProperties.getIdentityL1TtlSeconds();
        long maxSize = cacheProperties == null ? 5000L : Math.max(100L, cacheProperties.getIdentityL1MaxSize());
        this.identityCache = ttl > 0L
                ? Caffeine.newBuilder().maximumSize(maxSize).expireAfterWrite(Duration.ofSeconds(ttl)).build()
                : null;
        if (this.invalidationBus != null && this.identityCache != null) {
            this.invalidationBus.onIdentityEvict(this.identityCache::invalidate);
        }
    }

    public User requireCurrent() {
        return requireToken(StpUtil.getTokenValue());
    }

    public User requireToken(String token) {
        ThrowUtils.throwIf(token == null || token.isBlank(), ErrorCode.NOT_LOGIN_ERROR);
        Object loginId = StpUtil.getLoginIdByToken(token);
        ThrowUtils.throwIf(loginId == null, ErrorCode.NOT_LOGIN_ERROR);
        long userId;
        try { userId = Long.parseLong(loginId.toString()); }
        catch (NumberFormatException invalid) { throw new com.moonbird.picturebackend.exception.BusinessException(ErrorCode.NOT_LOGIN_ERROR); }
        User user = loadUserCached(userId);
        ThrowUtils.throwIf(user == null || user.getDeletedAt() != null || !"ACTIVE".equals(user.getStatus()),
                ErrorCode.NOT_LOGIN_ERROR);
        Object version = StpUtil.getTokenSessionByToken(token).get("authVersion");
        ThrowUtils.throwIf(version == null || !String.valueOf(user.getAuthVersion()).equals(version.toString()),
                ErrorCode.NOT_LOGIN_ERROR);
        return user;
    }

    private User loadUserCached(long userId) {
        if (identityCache == null) {
            return users.selectById(userId);
        }
        User cached = identityCache.getIfPresent(userId);
        if (cached != null) {
            return cached;
        }
        User loaded = users.selectById(userId);
        if (loaded != null) {
            identityCache.put(userId, loaded);
        }
        return loaded;
    }

    public void evictIdentity(Long userId) {
        if (userId == null) return;
        if (identityCache != null) {
            identityCache.invalidate(userId);
        }
        if (invalidationBus != null) {
            invalidationBus.publishIdentityEvict(userId);
        }
    }

    public void changeSecurity(Long targetId, String field, String value) {
        User actor = requireCurrent();
        ThrowUtils.throwIf(!"ADMIN".equals(actor.getRole()), ErrorCode.FORBIDDEN_ERROR);
        ThrowUtils.throwIf(!java.util.Set.of("role", "status").contains(field), ErrorCode.PARAMS_ERROR);
        var allowed = "role".equals(field) ? java.util.Set.of("USER", "ADMIN") : java.util.Set.of("ACTIVE", "DISABLED");
        ThrowUtils.throwIf(value == null || !allowed.contains(value), ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(targetId == null || targetId <= 0, ErrorCode.PARAMS_ERROR);
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM core.app_user WHERE id IN (?,?) ORDER BY id FOR UPDATE", actor.getId(),targetId);
            // Force fresh DB read for actor inside lock before modifying security state.
            evictIdentity(actor.getId());
            ThrowUtils.throwIf(!"ADMIN".equals(requireCurrent().getRole()),ErrorCode.FORBIDDEN_ERROR);
            var rows = jdbc.queryForList("SELECT role,status FROM core.app_user WHERE id=? AND deleted_at IS NULL FOR UPDATE", targetId);
            ThrowUtils.throwIf(rows.isEmpty(), ErrorCode.NOT_FOUND_ERROR);
            String oldValue = rows.getFirst().get(field).toString();
            if (oldValue.equals(value)) return;
            jdbc.update("UPDATE core.app_user SET " + field + "=?,auth_version=auth_version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?", value, targetId);
            jdbc.update("INSERT INTO core.user_security_audit(actor_user_id,target_user_id,action,old_value,new_value) VALUES(?,?,?,?,?)",
                    actor.getId(), targetId, field.toUpperCase(java.util.Locale.ROOT), oldValue, value);
        });
        // Immediately evict local & remote L1 identity caches and revoke Sa-Token sessions.
        evictIdentity(targetId);
        StpUtil.logout(targetId);
    }

    public record Summary(Long id, String account, String displayName, String avatarUrl, String role, String status, Long authVersion) {
        public static Summary of(User user) {
            return new Summary(user.getId(), user.getUserAccount(), user.getDisplayName(), null,
                    user.getRole(), user.getStatus(), user.getAuthVersion());
        }
    }
}
