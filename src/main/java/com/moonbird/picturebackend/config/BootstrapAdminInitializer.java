package com.moonbird.picturebackend.config;

import com.moonbird.picturebackend.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/** Creates the first platform administrator from deployment secrets on an empty database. */
@Slf4j
@Component
@Profile("!test")
public class BootstrapAdminInitializer implements ApplicationRunner {
    private final UserService users;
    private final JdbcTemplate jdbc;
    private final String account;
    private final String password;

    public BootstrapAdminInitializer(UserService users, JdbcTemplate jdbc,
            @Value("${BOOTSTRAP_ADMIN_ACCOUNT:}") String account,
            @Value("${BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        this.users = users;
        this.jdbc = jdbc;
        this.account = account == null ? "" : account.trim().toLowerCase(Locale.ROOT);
        this.password = password == null ? "" : password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (account.isBlank() && password.isBlank()) return;
        if (account.isBlank() || password.isBlank()) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_ACCOUNT and BOOTSTRAP_ADMIN_PASSWORD must be configured together");
        }
        if (!account.matches("[a-z0-9_]{4,64}") || password.length() < 8
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Bootstrap administrator credentials do not satisfy account/password rules");
        }

        var existing = jdbc.queryForList(
                "SELECT id,role,status FROM core.app_user WHERE LOWER(user_account)=? AND deleted_at IS NULL", account);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.getFirst();
            if (!"ADMIN".equals(row.get("role")) || !"ACTIVE".equals(row.get("status"))) {
                throw new IllegalStateException("Bootstrap administrator account already exists with a different role or status");
            }
            log.info("Bootstrap administrator already exists: account={}", account);
            return;
        }

        Long userId = users.userRegister(account, password, password);
        int changed = jdbc.update("UPDATE core.app_user SET role='ADMIN',display_name=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND role='USER'",
                "Platform Administrator", userId);
        if (changed != 1) throw new IllegalStateException("Failed to promote bootstrap administrator");
        log.info("Bootstrap administrator created: account={}", account);
    }
}
