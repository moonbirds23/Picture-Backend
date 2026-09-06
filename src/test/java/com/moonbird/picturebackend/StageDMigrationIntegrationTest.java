package com.moonbird.picturebackend;

import cn.hutool.crypto.digest.BCrypt;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="RUN_EXTERNAL_INTEGRATION_TESTS",matches="true")
class StageDMigrationIntegrationTest {
    private Flyway flyway(String url,String target) {
        var config=Flyway.configure().dataSource(url,System.getenv("DB_USERNAME"),System.getenv("DB_PASSWORD"))
                .locations("classpath:db/migration/core").schemas("core").defaultSchema("core")
                .table("core_flyway_schema_history");
        if(target!=null) config.target(target);
        return config.load();
    }
    private Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url,System.getenv("DB_USERNAME"),System.getenv("DB_PASSWORD"));
    }
    private void fixture(boolean bcrypt) throws Exception {
        String base=System.getenv("DB_URL");
        assertThat(base).matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/picture_stage_d[a-z_]*");
        String database="picture_stage_d_migration_"+UUID.randomUUID().toString().replace("-","");
        String url=base.substring(0,base.lastIndexOf('/')+1)+database;
        try(var root=connect(base);var statement=root.createStatement()) { statement.execute("CREATE DATABASE "+database); }
        try {
            flyway(url,"2").migrate();
            try(var connection=connect(url);var insert=connection.prepareStatement("INSERT INTO core.app_user(id,user_account,user_password,user_name) VALUES(42,'migration_user',?,'Migration')")) {
                insert.setString(1,bcrypt?BCrypt.hashpw("migration-password",BCrypt.gensalt(4)):"0123456789abcdef0123456789abcdef");
                insert.executeUpdate();
            }
            if(bcrypt) {
                var migrated=flyway(url,null);migrated.migrate();
                assertThat(migrated.migrate().migrationsExecuted).isZero();
                migrated.validate();
                try(var connection=connect(url);var statement=connection.createStatement()) {
                    var rows=statement.executeQuery("SELECT password_hash,display_name FROM core.app_user WHERE id=42");
                    assertThat(rows.next()).isTrue();assertThat(BCrypt.checkpw("migration-password",rows.getString(1))).isTrue();
                    assertThat(rows.getString(2)).isEqualTo("Migration");
                    rows=statement.executeQuery("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='core' AND column_name IN ('user_password','is_delete','space_kind','legacy_review_status')");
                    rows.next();assertThat(rows.getInt(1)).isZero();
                    rows=statement.executeQuery("SELECT COUNT(*) FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='core' AND NOT t.tgisinternal AND t.tgname<>'picture_resource_version'");
                    rows.next();assertThat(rows.getInt(1)).isZero();
                    rows=statement.executeQuery("SELECT COUNT(*) FROM pg_trigger WHERE tgname='picture_resource_version'");
                    rows.next();assertThat(rows.getInt(1)).isEqualTo(1);
                }
            } else {
                assertThatThrownBy(()->flyway(url,null).migrate()).hasMessageContaining("Legacy password hashes present");
                try(var connection=connect(url);var statement=connection.createStatement()) {
                    var rows=statement.executeQuery("SELECT user_password FROM core.app_user WHERE id=42");
                    assertThat(rows.next()).isTrue();assertThat(rows.getString(1)).isEqualTo("0123456789abcdef0123456789abcdef");
                }
            }
        } finally {
            // Only the random database created by this test is removed, never the caller's database.
            try(var root=connect(base);var statement=root.createStatement()) { statement.execute("DROP DATABASE "+database); }
        }
    }
    @Test void upgradesBcryptV2DataAndValidatesRepeatedMigrate() throws Exception { fixture(true); }
    @Test void refusesMd5WithoutDeletingData() throws Exception { fixture(false); }
}
