package com.moonbird.picturebackend;

import com.moonbird.picturebackend.config.CosClientConfig;
import com.moonbird.picturebackend.config.PictureUploadProperties;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.manager.upload.PictureFileValidator;
import com.moonbird.picturebackend.manager.upload.UrlPictureUpload;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

import java.io.File;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UploadSafetyTest {
    private COSClient client;
    private CosManager manager;
    private FilePictureUpload uploader;

    @BeforeEach
    void setup() {
        client = mock(COSClient.class);
        manager = new CosManager();
        CosClientConfig config = new CosClientConfig();
        config.setBucket("test-bucket");
        config.setHost("https://cos.invalid");
        ReflectionTestUtils.setField(manager, "config", config);
        ReflectionTestUtils.setField(manager, "cosClient", client);
        uploader = new FilePictureUpload();
        ReflectionTestUtils.setField(uploader, "cosManager", manager);
        PictureUploadProperties properties = new PictureUploadProperties();
        ReflectionTestUtils.setField(uploader, "pictureFileValidator", new PictureFileValidator(properties));
    }

    @Test
    void storesOriginalAndOnlyOneTrackedThumbnail() throws Exception {
        AtomicReference<PutObjectRequest> captured = new AtomicReference<>();
        AtomicReference<File> temp = new AtomicReference<>();
        when(client.putObject(any(PutObjectRequest.class))).thenAnswer(invocation -> {
            PutObjectRequest request = invocation.getArgument(0);
            captured.set(request);
            temp.set(request.getFile());
            return responseFor(request.getKey(), true);
        });
        byte[] content = pngBytes(1, 2, 3);
        UploadPictureResult result = uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/png", content), "picture/42");
        assertThat(result.getObjectKey()).startsWith("picture/42/").endsWith(".png");
        assertThat(result.getThumbnailObjectKey()).isEqualTo(result.getObjectKey() + ".thumbnail.webp");
        assertThat(result.getPicHash()).isEqualTo(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(content)));
        assertThat(result.getPicSize()).isEqualTo((long) content.length);
        assertThat(captured.get().getPicOperations().getRules()).hasSize(1);
        assertThat(captured.get().getPicOperations().getRules().getFirst().getFileId())
                .isEqualTo("/" + result.getThumbnailObjectKey());
        assertThat(temp.get()).doesNotExist();
        verify(client, never()).deleteObject(anyString(), anyString());
    }

    @Test
    void uncertainPutFailureAttemptsBothKeysEvenIfFirstDeleteFails() {
        when(client.putObject(any(PutObjectRequest.class))).thenThrow(new IllegalStateException("timeout"));
        doThrow(new IllegalStateException("unavailable")).doNothing()
                .when(client).deleteObject(anyString(), anyString());
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/png", pngBytes(1)), "picture/42"))
                .isInstanceOf(BusinessException.class);
        verify(client, times(2)).deleteObject(eq("test-bucket"), startsWith("picture/42/"));
    }

    @Test
    void missingThumbnailCompensatesBothKnownObjects() {
        when(client.putObject(any(PutObjectRequest.class))).thenAnswer(invocation ->
                responseFor(((PutObjectRequest) invocation.getArgument(0)).getKey(), false));
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/png", pngBytes(1)), "picture/42"))
                .isInstanceOf(BusinessException.class);
        verify(client, times(2)).deleteObject(eq("test-bucket"), startsWith("picture/42/"));
    }

    @Test
    void emptyFileNeverCallsCos() {
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/png", new byte[0]), "picture/42"))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(client);
    }

    @Test
    void cleanupDeduplicatesAndReturnsFailuresWithoutSkippingOthers() {
        doThrow(new IllegalStateException("failed")).when(client).deleteObject("test-bucket", "a");
        assertThat(manager.cleanupObjects(null, "", "a", "a", "b")).containsExactly("a");
        verify(client).deleteObject("test-bucket", "a");
        verify(client).deleteObject("test-bucket", "b");
        verifyNoMoreInteractions(client);
        assertThat(manager.resolveObjectKey("https://untrusted.invalid/a?secret=anything")).isNull();
    }

    @Test
    void urlImportFailsClosedForEveryDestinationWithoutCosCalls() {
        UrlPictureUpload urlUploader = new UrlPictureUpload();
        ReflectionTestUtils.setField(urlUploader, "cosManager", manager);
        for (String url : List.of("http://127.0.0.1/", "http://169.254.169.254/",
                "http://[::1]/", "https://example.com/image.png", "file:///etc/passwd")) {
            assertThatThrownBy(() -> urlUploader.uploadPicture(url, "picture/42"))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getCode()).isEqualTo(40300));
        }
        verifyNoInteractions(client);
    }

    @Test
    void rejectsSpoofedMimeAndSignatureBeforeCos() {
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/jpeg", pngBytes(1)), "picture/42"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(40000));
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "test.png", "image/png", new byte[]{1, 2, 3}), "picture/42"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(40000));
        verifyNoInteractions(client);
    }

    @Test
    void configurableTenMegabyteBoundaryIsSharedByBusinessValidator() {
        PictureUploadProperties properties = new PictureUploadProperties();
        properties.setMaxImageSize(DataSize.ofMegabytes(10));
        PictureFileValidator validator = new PictureFileValidator(properties);
        MultipartFileStub tooLarge = new MultipartFileStub(10 * 1024 * 1024L + 1);
        assertThatThrownBy(() -> validator.validate(tooLarge))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getMessage()).contains("10MB"));
    }

    private PutObjectResult responseFor(String key, boolean withThumbnail) {
        PutObjectResult response = mock(PutObjectResult.class, RETURNS_DEEP_STUBS);
        when(response.getCiUploadResult().getOriginalInfo().getImageInfo().getWidth()).thenReturn(8);
        when(response.getCiUploadResult().getOriginalInfo().getImageInfo().getHeight()).thenReturn(8);
        when(response.getCiUploadResult().getOriginalInfo().getImageInfo().getFormat()).thenReturn("png");
        CIObject thumbnail = mock(CIObject.class);
        when(thumbnail.getKey()).thenReturn("/" + manager.thumbnailKey(key));
        when(response.getCiUploadResult().getProcessResults().getObjectList())
                .thenReturn(withThumbnail ? List.of(thumbnail) : List.of());
        return response;
    }

    private static byte[] pngBytes(int... tail) {
        byte[] bytes = new byte[8 + tail.length];
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a};
        System.arraycopy(signature, 0, bytes, 0, signature.length);
        for (int i = 0; i < tail.length; i++) bytes[8 + i] = (byte) tail[i];
        return bytes;
    }

    private static final class MultipartFileStub extends MockMultipartFile {
        private final long declaredSize;

        private MultipartFileStub(long declaredSize) {
            super("file", "large.png", "image/png", pngBytes());
            this.declaredSize = declaredSize;
        }

        @Override
        public long getSize() {
            return declaredSize;
        }
    }
}
