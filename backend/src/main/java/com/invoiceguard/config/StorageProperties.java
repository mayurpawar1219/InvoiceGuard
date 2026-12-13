package com.invoiceguard.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "invoiceguard.storage")
public record StorageProperties(
        @NotBlank
        @DefaultValue("./storage/invoices")
        String rootDir,

        @NotNull
        @DefaultValue("10MB")
        DataSize maxFileSize
) {
    public long maxFileSizeBytes() {
        return maxFileSize.toBytes();
    }
}
