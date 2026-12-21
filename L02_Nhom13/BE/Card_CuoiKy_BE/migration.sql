
ALTER TABLE cards
    ADD COLUMN full_name VARCHAR(100) NULL,
    ADD COLUMN phone_number VARCHAR(20) NULL,
    ADD COLUMN balance BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN expired_date VARCHAR(20) NULL,
    ADD COLUMN is_inside TINYINT(1) NOT NULL DEFAULT 0,
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN lock_reason VARCHAR(255) NULL,
    ADD COLUMN must_change_pin TINYINT(1) NOT NULL DEFAULT 1,
    ADD COLUMN avatar MEDIUMTEXT NULL;

CREATE TABLE IF NOT EXISTS payment_orders (
    order_id VARCHAR(64) PRIMARY KEY,
    card_id INT NOT NULL,
    amount BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    pay_url TEXT NULL,
    gateway_trans_id VARCHAR(64) NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_payment_orders_card FOREIGN KEY (card_id) REFERENCES cards(id)
);
