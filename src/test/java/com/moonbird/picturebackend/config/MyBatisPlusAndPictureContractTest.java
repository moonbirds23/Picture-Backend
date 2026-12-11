package com.moonbird.picturebackend.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.vo.PictureVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MyBatisPlusAndPictureContractTest {

    @Test
    void paginationInterceptorUsesPostgreSqlDialect() {
        MyBatisPlusConfig config = new MyBatisPlusConfig();
        MybatisPlusInterceptor interceptor = config.mybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = interceptor.getInterceptors().stream()
                .filter(PaginationInnerInterceptor.class::isInstance)
                .map(PaginationInnerInterceptor.class::cast)
                .findFirst()
                .orElseThrow();
        assertEquals(DbType.POSTGRE_SQL, pagination.getDbType());
    }

    @Test
    void pictureVoPreservesModerationStateAndDerivedThumbnailUrl() {
        Picture picture = new Picture();
        picture.setId(42L);
        picture.setName("sunset");
        picture.setTags("[\"nature\",\"sunset\"]");
        picture.setVisibility("PUBLIC");
        picture.setReviewState("APPROVED");
        picture.setModerationState("PASS");

        PictureVO vo = PictureVO.objToVo(picture);
        assertEquals("/api/v1/pictures/42/content", vo.getUrl());
        assertEquals("/api/v1/pictures/42/thumbnail", vo.getThumbnailUrl());
        assertEquals("PASS", vo.getModerationState());
        assertEquals("APPROVED", vo.getReviewState());
    }
}
