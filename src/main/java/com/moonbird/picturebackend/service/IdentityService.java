package com.moonbird.picturebackend.service;

import cn.dev33.satoken.stp.StpUtil;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.mapper.UserMapper;
import com.moonbird.picturebackend.model.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class IdentityService {
    private final UserMapper users;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public User requireCurrent() {
        return requireToken(StpUtil.getTokenValue());
    }

    public User requireToken(String token) {
        ThrowUtils.throwIf(token == null || token.isBlank(), ErrorCode.NOT_LOGIN_ERROR);
        Object loginId = StpUtil.getLoginIdByToken(token);
        ThrowUtils.throwIf(loginId == null, ErrorCode.NOT_LOGIN_ERROR);
        User user;
        try { user = users.selectById(Long.parseLong(loginId.toString())); }
        catch (NumberFormatException invalid) { throw new com.moonbird.picturebackend.exception.BusinessException(ErrorCode.NOT_LOGIN_ERROR); }
        ThrowUtils.throwIf(user == null || user.getDeletedAt() != null || !"ACTIVE".equals(user.getStatus()),
                ErrorCode.NOT_LOGIN_ERROR);
        Object version = StpUtil.getTokenSessionByToken(token).get("authVersion");
        ThrowUtils.throwIf(version == null || !String.valueOf(user.getAuthVersion()).equals(version.toString()),
                ErrorCode.NOT_LOGIN_ERROR);
        return user;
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
            ThrowUtils.throwIf(!"ADMIN".equals(requireCurrent().getRole()),ErrorCode.FORBIDDEN_ERROR);
            var rows = jdbc.queryForList("SELECT role,status FROM core.app_user WHERE id=? AND deleted_at IS NULL FOR UPDATE", targetId);
            ThrowUtils.throwIf(rows.isEmpty(), ErrorCode.NOT_FOUND_ERROR);
            String oldValue = rows.getFirst().get(field).toString();
            if (oldValue.equals(value)) return;
            jdbc.update("UPDATE core.app_user SET " + field + "=?,auth_version=auth_version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?", value, targetId);
            jdbc.update("INSERT INTO core.user_security_audit(actor_user_id,target_user_id,action,old_value,new_value) VALUES(?,?,?,?,?)",
                    actor.getId(), targetId, field.toUpperCase(java.util.Locale.ROOT), oldValue, value);
        });
        // The durable version is committed first: failed Redis revocation cannot revive an old token.
        StpUtil.logout(targetId);
    }

    public record Summary(Long id, String account, String displayName, String avatarUrl, String role, String status, Long authVersion) {
        public static Summary of(User user) {
            return new Summary(user.getId(), user.getUserAccount(), user.getDisplayName(), null,
                    user.getRole(), user.getStatus(), user.getAuthVersion());
        }
    }
}
