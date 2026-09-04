package com.moonbird.picturebackend;

import com.qcloud.cos.COSClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class PictureBackendApplicationTests {

    @MockitoBean
    private COSClient cosClient;

    @Test
    void contextLoads() {
    }

}
