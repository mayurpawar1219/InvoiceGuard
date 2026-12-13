CREATE TABLE invoices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    vendor_name VARCHAR(255) NULL,
    normalized_vendor_name VARCHAR(255) COLLATE utf8mb4_0900_bin NULL,
    invoice_number VARCHAR(100) NULL,
    normalized_invoice_number VARCHAR(100) COLLATE utf8mb4_0900_bin NULL,
    invoice_date DATE NULL,
    due_date DATE NULL,
    currency CHAR(3) NULL,
    subtotal DECIMAL(19, 2) NULL,
    tax_amount DECIMAL(19, 2) NULL,
    grand_total DECIMAL(19, 2) NULL,
    verification_status VARCHAR(40) NOT NULL,
    review_status VARCHAR(40) NOT NULL,
    original_file_name VARCHAR(255) NOT NULL,
    stored_file_path VARCHAR(512) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    file_size_bytes BIGINT NOT NULL,
    file_sha256 CHAR(64) NOT NULL,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    archived_at DATETIME(6) NULL,
    active_file_sha256 CHAR(64)
        GENERATED ALWAYS AS (CASE WHEN archived = 0 THEN file_sha256 ELSE NULL END) STORED,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT chk_invoices_file_size_positive CHECK (file_size_bytes > 0),
    CONSTRAINT uq_invoices_active_sha256 UNIQUE (active_file_sha256),
    KEY idx_invoices_normalized_vendor_number (normalized_vendor_name, normalized_invoice_number, archived),
    KEY idx_invoices_active_queue (archived, verification_status, review_status, created_at),
    KEY idx_invoices_file_sha256 (file_sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE invoice_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    invoice_id BIGINT NOT NULL,
    line_number INT NOT NULL,
    description VARCHAR(500) NULL,
    quantity DECIMAL(19, 4) NULL,
    unit_price DECIMAL(19, 4) NULL,
    line_total DECIMAL(19, 2) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_invoice_items_invoice
        FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE RESTRICT,
    CONSTRAINT chk_invoice_items_line_number_positive CHECK (line_number > 0),
    KEY idx_invoice_items_invoice_line (invoice_id, line_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE verification_issues (
    id BIGINT NOT NULL AUTO_INCREMENT,
    invoice_id BIGINT NOT NULL,
    field_name VARCHAR(100) NULL,
    issue_type VARCHAR(50) NOT NULL,
    severity VARCHAR(20) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    blocks_approval BOOLEAN NOT NULL,
    resolved BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL,
    resolved_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_verification_issues_invoice
        FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE RESTRICT,
    KEY idx_verification_issues_invoice_resolved (invoice_id, resolved, blocks_approval)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE audit_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    invoice_id BIGINT NOT NULL,
    action VARCHAR(50) NOT NULL,
    previous_value TEXT NULL,
    new_value TEXT NULL,
    performed_by VARCHAR(120) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_invoice
        FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE RESTRICT,
    KEY idx_audit_logs_invoice_occurred (invoice_id, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
