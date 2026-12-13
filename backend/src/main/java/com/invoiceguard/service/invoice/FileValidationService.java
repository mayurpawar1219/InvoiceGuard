package com.invoiceguard.service.invoice;

import com.invoiceguard.config.StorageProperties;
import com.invoiceguard.exception.InvalidFileException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class FileValidationService {

    private static final int HEADER_PROBE_BYTES = 8;
    private static final int MAX_ORIGINAL_FILENAME_LENGTH = 255;

    private static final Map<String, String> EXTENSION_TO_MIME = Map.of(
            "pdf", "application/pdf",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png"
    );

    private static final Set<String> GENERIC_CLIENT_MIME_TYPES = Set.of(
            "application/octet-stream",
            "binary/octet-stream"
    );

    private final StorageProperties storageProperties;

    public FileValidationService(StorageProperties storageProperties) {
        this.storageProperties = storageProperties;
    }

    public ValidatedFile validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new InvalidFileException("EMPTY_FILE", "Uploaded file must not be empty.");
        }

        if (file.getSize() > storageProperties.maxFileSizeBytes()) {
            throw new InvalidFileException(
                    "FILE_TOO_LARGE",
                    "Uploaded file exceeds maximum allowed size of " + storageProperties.maxFileSizeBytes() + " bytes."
            );
        }

        String sanitizedOriginalName = sanitizeFilename(file.getOriginalFilename());
        String extension = extractExtension(sanitizedOriginalName);
        String expectedMimeFromExt = EXTENSION_TO_MIME.get(extension);
        if (expectedMimeFromExt == null) {
            throw new InvalidFileException("UNSUPPORTED_FILE_TYPE", "Only PDF, JPG, and PNG files are supported.");
        }

        byte[] header = readHeader(file);
        String detectedMime = detectMimeByMagicBytes(header);
        if (detectedMime == null) {
            throw new InvalidFileException(
                    "INVALID_FILE_SIGNATURE",
                    "File content does not match a valid PDF, JPEG, or PNG signature."
            );
        }

        if (!detectedMime.equals(expectedMimeFromExt)) {
            throw new InvalidFileException(
                    "FILE_SIGNATURE_MISMATCH",
                    "File extension '." + extension + "' does not match actual file content signature."
            );
        }

        String declaredContentType = normalizeMime(file.getContentType());
        if (StringUtils.hasText(declaredContentType)
                && !GENERIC_CLIENT_MIME_TYPES.contains(declaredContentType)
                && !isCompatibleDeclaredMime(declaredContentType, detectedMime)) {
            throw new InvalidFileException(
                    "UNSUPPORTED_MEDIA_TYPE",
                    "Declared MIME type '" + declaredContentType + "' does not match verified file signature."
            );
        }

        String canonicalExtension = "jpeg".equals(extension) ? "jpg" : extension;
        return new ValidatedFile(sanitizedOriginalName, canonicalExtension, detectedMime, file.getSize());
    }

    private String sanitizeFilename(String rawFilename) {
        if (!StringUtils.hasText(rawFilename)) {
            throw new InvalidFileException("INVALID_FILENAME", "Uploaded file must include a filename.");
        }
        String withoutControlChars = stripControlCharacters(rawFilename);
        String baseName = Paths.get(withoutControlChars.replace('\\', '/')).getFileName().toString().trim();
        if (!StringUtils.hasText(baseName) || baseName.contains("..")) {
            throw new InvalidFileException("INVALID_FILENAME", "Uploaded filename is invalid.");
        }
        if (baseName.length() > MAX_ORIGINAL_FILENAME_LENGTH) {
            baseName = baseName.substring(baseName.length() - MAX_ORIGINAL_FILENAME_LENGTH);
        }
        return baseName;
    }

    private String stripControlCharacters(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (!Character.isISOControl(ch)) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private String extractExtension(String filename) {
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == filename.length() - 1) {
            throw new InvalidFileException("UNSUPPORTED_FILE_TYPE", "Uploaded file must have a .pdf, .jpg, .jpeg, or .png extension.");
        }
        return filename.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
    }

    private byte[] readHeader(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(HEADER_PROBE_BYTES);
        } catch (IOException ex) {
            throw new InvalidFileException("UNREADABLE_FILE", "Unable to inspect uploaded file content.");
        }
    }

    private String detectMimeByMagicBytes(byte[] header) {
        if (header.length >= 5
                && header[0] == 0x25 // %
                && header[1] == 0x50 // P
                && header[2] == 0x44 // D
                && header[3] == 0x46 // F
                && header[4] == 0x2D) { // -
            return "application/pdf";
        }
        if (header.length >= 3
                && (header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (header.length >= 8
                && (header[0] & 0xFF) == 0x89
                && header[1] == 0x50
                && header[2] == 0x4E
                && header[3] == 0x47
                && header[4] == 0x0D
                && header[5] == 0x0A
                && header[6] == 0x1A
                && header[7] == 0x0A) {
            return "image/png";
        }
        return null;
    }

    private String normalizeMime(String contentType) {
        if (!StringUtils.hasText(contentType)) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        String base = semicolon >= 0 ? contentType.substring(0, semicolon) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isCompatibleDeclaredMime(String declared, String detected) {
        if (declared.equals(detected)) {
            return true;
        }
        return "image/jpeg".equals(detected) && "image/jpg".equals(declared);
    }

    public record ValidatedFile(
            String originalFileName,
            String canonicalExtension,
            String contentType,
            long fileSizeBytes
    ) {
    }
}
