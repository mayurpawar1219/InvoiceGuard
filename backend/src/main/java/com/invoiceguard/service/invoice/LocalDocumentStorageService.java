package com.invoiceguard.service.invoice;

import com.invoiceguard.config.StorageProperties;
import com.invoiceguard.exception.ResourceNotFoundException;
import com.invoiceguard.exception.StorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class LocalDocumentStorageService implements DocumentStorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalDocumentStorageService.class);
    private static final int BUFFER_SIZE = 8192;

    private final Path rootDir;

    public LocalDocumentStorageService(StorageProperties storageProperties) {
        this.rootDir = Paths.get(storageProperties.rootDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootDir);
        } catch (IOException ex) {
            throw new StorageException("Could not initialize invoice storage directory.", ex);
        }
    }

    @Override
    public StoredDocument store(MultipartFile file, String extension) {
        LocalDate utcDate = LocalDate.now(ZoneOffset.UTC);
        String relativePath = String.format("%04d/%02d/%s.%s",
                utcDate.getYear(),
                utcDate.getMonthValue(),
                UUID.randomUUID(),
                extension);

        Path targetPath = resolveSafely(relativePath);
        try {
            Files.createDirectories(targetPath.getParent());

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long totalBytes = 0L;
            byte[] buffer = new byte[BUFFER_SIZE];

            try (DigestInputStream in = new DigestInputStream(file.getInputStream(), digest);
                 OutputStream out = Files.newOutputStream(targetPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    totalBytes += read;
                }
            }

            String sha256Hex = HexFormat.of().formatHex(digest.digest());
            return new StoredDocument(relativePath, sha256Hex, totalBytes);
        } catch (IOException | NoSuchAlgorithmException ex) {
            deleteQuietly(relativePath);
            throw new StorageException("Failed to store uploaded invoice document.", ex);
        }
    }

    @Override
    public Resource loadAsResource(String storedFilePath) {
        Path resolved = resolveSafely(storedFilePath);
        if (!Files.exists(resolved) || !Files.isRegularFile(resolved) || !Files.isReadable(resolved)) {
            throw new ResourceNotFoundException("Stored invoice document file could not be found.");
        }
        return new FileSystemResource(resolved);
    }

    @Override
    public byte[] readBytes(String storedFilePath) {
        Path resolved = resolveSafely(storedFilePath);
        if (!Files.exists(resolved) || !Files.isRegularFile(resolved) || !Files.isReadable(resolved)) {
            throw new ResourceNotFoundException("Stored invoice document file could not be found.");
        }
        try {
            return Files.readAllBytes(resolved);
        } catch (IOException ex) {
            throw new StorageException("Failed to read stored invoice document.", ex);
        }
    }

    @Override
    public void deleteQuietly(String storedFilePath) {
        if (!StringUtils.hasText(storedFilePath)) {
            return;
        }
        try {
            Path resolved = resolveSafely(storedFilePath);
            Files.deleteIfExists(resolved);
        } catch (Exception ex) {
            log.warn("Compensating cleanup failed for stored document '{}': {}", storedFilePath, ex.getMessage());
        }
    }

    private Path resolveSafely(String relativePath) {
        if (!StringUtils.hasText(relativePath)) {
            throw new StorageException("Document storage path is empty.");
        }
        Path resolved = rootDir.resolve(relativePath).normalize();
        if (!resolved.startsWith(rootDir) || resolved.equals(rootDir)) {
            throw new StorageException("Invalid document storage path traversal attempt.");
        }
        return resolved;
    }
}
