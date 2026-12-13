package com.invoiceguard.service.invoice;

import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

public interface DocumentStorageService {

    StoredDocument store(MultipartFile file, String extension);

    Resource loadAsResource(String storedFilePath);

    byte[] readBytes(String storedFilePath);

    void deleteQuietly(String storedFilePath);

    record StoredDocument(
            String relativeStoragePath,
            String sha256Hex,
            long sizeBytes
    ) {
    }
}
