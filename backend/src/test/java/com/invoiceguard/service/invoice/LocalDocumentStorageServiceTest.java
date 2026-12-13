package com.invoiceguard.service.invoice;

import com.invoiceguard.config.StorageProperties;
import com.invoiceguard.exception.ResourceNotFoundException;
import com.invoiceguard.exception.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalDocumentStorageServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void storesComputesSha256LoadsAndDeletesSafely() throws Exception {
        LocalDocumentStorageService storage = new LocalDocumentStorageService(new StorageProperties(tempDir.toString(), DataSize.ofMegabytes(10)));
        byte[] content = "%PDF-1.4 sample invoice bytes".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "../evil-name.pdf", "application/pdf", content);

        DocumentStorageService.StoredDocument stored = storage.store(file, "pdf");

        String expectedSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        assertThat(stored.sha256Hex()).isEqualTo(expectedSha);
        assertThat(stored.sizeBytes()).isEqualTo(content.length);
        assertThat(stored.relativeStoragePath()).endsWith(".pdf").doesNotContain("evil-name");

        Resource loaded = storage.loadAsResource(stored.relativeStoragePath());
        assertThat(loaded.exists()).isTrue();
        assertThat(storage.readBytes(stored.relativeStoragePath())).isEqualTo(content);

        storage.deleteQuietly(stored.relativeStoragePath());
        assertThat(Files.exists(tempDir.resolve(stored.relativeStoragePath()))).isFalse();
    }

    @Test
    void rejectsPathTraversalAttempts() {
        LocalDocumentStorageService storage = new LocalDocumentStorageService(new StorageProperties(tempDir.toString(), DataSize.ofMegabytes(10)));

        assertThatThrownBy(() -> storage.loadAsResource("../../etc/passwd"))
                .isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> storage.readBytes("missing/file.pdf"))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
