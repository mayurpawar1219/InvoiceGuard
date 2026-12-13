package com.invoiceguard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class InvoiceGuardApplication {

    public static void main(String[] args) {
        SpringApplication.run(InvoiceGuardApplication.class, args);
    }
}
