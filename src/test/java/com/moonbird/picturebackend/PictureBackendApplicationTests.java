package com.moonbird.picturebackend;

import com.qcloud.cos.COSClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.unit.DataSize;

import jakarta.annotation.Resource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class PictureBackendApplicationTests {

    @MockitoBean
    private COSClient cosClient;

    @Resource
    private com.moonbird.picturebackend.config.PictureUploadProperties uploadProperties;

    @Test
    void contextLoads() {
        assertThat(uploadProperties.getMaxImageSize()).isEqualTo(DataSize.ofMegabytes(10));
    }

}
