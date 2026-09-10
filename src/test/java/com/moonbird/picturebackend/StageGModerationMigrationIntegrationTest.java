package com.moonbird.picturebackend;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="RUN_STAGE_G_DB_TESTS",matches="true")
class StageGModerationMigrationIntegrationTest {
    private Connection connect(String url) throws Exception {
        return DriverManager.getConnection(url,System.getenv("DB_USERNAME"),System.getenv("DB_PASSWORD"));
    }
    private Flyway flyway(String url,String target) {
        var config=Flyway.configure().dataSource(url,System.getenv("DB_USERNAME"),System.getenv("DB_PASSWORD"))
                .locations("classpath:db/migration/core").schemas("core").defaultSchema("core")
                .table("core_flyway_schema_history");
        if(target!=null)config.target(target);
        return config.load();
    }

    @Test void emptyDatabaseMigratesDirectlyAndValidates() throws Exception {
        String base=System.getenv("DB_URL");
        assertThat(base).matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/picture_ai");
        String database="picture_stage_g_empty_"+UUID.randomUUID().toString().replace("-","");
        String url=base.substring(0,base.lastIndexOf('/')+1)+database;
        try(var root=connect(base);var statement=root.createStatement()){statement.execute("CREATE DATABASE "+database);}
        try {
            Flyway migrated=flyway(url,null);
            assertThat(migrated.migrate().migrationsExecuted).isPositive();
            migrated.validate();
            assertThat(migrated.migrate().migrationsExecuted).isZero();
            try(var connection=connect(url);var statement=connection.createStatement()) {
                var row=statement.executeQuery("""
                        SELECT COUNT(*) FROM information_schema.tables
                         WHERE table_schema='core'
                           AND table_name IN ('content_moderation','picture_provenance')
                        """);
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).isEqualTo(2);
            }
        } finally {
            try(var root=connect(base);var statement=root.createStatement()){
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='"+database+"'");
                statement.execute("DROP DATABASE "+database);
            }
        }
    }

    @Test void emptyAndExistingDataUpgradeConstraintsAndInvalidationAreRepeatable() throws Exception {
        String base=System.getenv("DB_URL");
        assertThat(base).matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/picture_ai");
        String database="picture_stage_g_"+UUID.randomUUID().toString().replace("-","");
        String url=base.substring(0,base.lastIndexOf('/')+1)+database;
        try(var root=connect(base);var statement=root.createStatement()){statement.execute("CREATE DATABASE "+database);}
        try {
            flyway(url,"7").migrate();
            try(var connection=connect(url);var statement=connection.createStatement()){
                statement.execute("""
                    INSERT INTO core.app_user(id,user_account,password_hash,display_name,role,status)
                    VALUES(42,'g1_user','$2a$10$7EqJtq98hPqEX7fNZaFWoO5lLCeR2qW3K6qYqYAnN2jVYwJ4GZp3K','G1','USER','ACTIVE')
                    """);
                statement.execute("""
                    INSERT INTO core.picture(id,name,owner_user_id,object_key,pic_hash,source_type,
                        storage_location,visibility,review_status)
                    VALUES(99,'legacy',42,'legacy/key','aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                        'UPLOAD','MAIN','PUBLIC','APPROVED')
                    """);
            }
            Flyway migrated=flyway(url,null);migrated.migrate();
            assertThat(migrated.migrate().migrationsExecuted).isZero();
            migrated.validate();
            try(var connection=connect(url);var statement=connection.createStatement()){
                var row=statement.executeQuery("SELECT moderation_state,resource_version FROM core.picture WHERE id=99");
                assertThat(row.next()).isTrue();assertThat(row.getString(1)).isEqualTo("NOT_CHECKED");
                assertThat(row.getLong(2)).isEqualTo(1);
                row=statement.executeQuery("SELECT COUNT(*) FROM core.picture_provenance WHERE picture_id=99");
                row.next();assertThat(row.getInt(1)).isZero();

                statement.execute("UPDATE core.picture SET moderation_state='PASS',moderated_resource_version=1,moderation_policy_version='g1-v1',moderated_at=now() WHERE id=99");
                statement.execute("UPDATE core.picture SET name='changed' WHERE id=99");
                row=statement.executeQuery("SELECT resource_version,moderation_state,moderated_resource_version FROM core.picture WHERE id=99");
                row.next();assertThat(row.getLong(1)).isEqualTo(2);assertThat(row.getString(2)).isEqualTo("NOT_CHECKED");assertThat(row.getObject(3)).isNull();

                statement.execute("INSERT INTO core.content_moderation(actor_user_id,subject_type,subject_ref,picture_id,resource_version,content_sha256,scene,policy_version,decision,label,score,provider,latency_ms,created_at) VALUES(42,'PICTURE','99',99,2,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','GALLERY_UPLOAD','g1-v1','PASS','Normal',0,'TENCENT_IMS',1,now())");
                assertThatThrownBy(()->statement.execute("UPDATE core.content_moderation SET decision='BLOCK' WHERE picture_id=99"));
                assertThatThrownBy(()->statement.execute("INSERT INTO core.content_moderation(actor_user_id,subject_type,subject_ref,picture_id,resource_version,content_sha256,scene,policy_version,decision,score,provider,latency_ms,created_at) VALUES(42,'PICTURE','99',99,2,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','GALLERY_UPLOAD','g1-v1','PASS',101,'TENCENT_IMS',1,now())"));
                statement.execute("INSERT INTO core.picture_provenance(picture_id,ai_generated) VALUES(99,false)");
                assertThatThrownBy(()->statement.execute("UPDATE core.picture_provenance SET ai_generated=true WHERE picture_id=99"));
            }
        } finally {
            try(var root=connect(base);var statement=root.createStatement()){
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='"+database+"'");
                statement.execute("DROP DATABASE "+database);
            }
        }
    }
}
