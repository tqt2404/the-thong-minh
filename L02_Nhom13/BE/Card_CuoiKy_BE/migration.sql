
ALTER TABLE cards
    ADD COLUMN full_name VARCHAR(100) NULL,
    ADD COLUMN phone_number VARCHAR(20) NULL,
    ADD COLUMN balance BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN expired_date VARCHAR(20) NULL,
    ADD COLUMN is_inside TINYINT(1) NOT NULL DEFAULT 0,
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN lock_reason VARCHAR(255) NULL,
    ADD COLUMN must_change_pin TINYINT(1) NOT NULL DEFAULT 1,
    ADD COLUMN avatar MEDIUMTEXT NULL,
    ADD COLUMN created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP;

ALTER TABLE card_logs
    ADD COLUMN game_id INT NULL AFTER card_id,
    ADD COLUMN admin_id VARCHAR(36) NULL AFTER game_id,
    ADD CONSTRAINT fk_card_logs_game FOREIGN KEY (game_id) REFERENCES games(id) ON DELETE SET NULL,
    ADD CONSTRAINT fk_card_logs_admin FOREIGN KEY (admin_id) REFERENCES admins(id) ON DELETE SET NULL;

-- Backfill game_id cho dữ liệu lịch sử chơi game cũ (nếu có)
UPDATE card_logs l
JOIN games g ON l.action_type = 'GAME_PLAY' AND TRIM(REPLACE(l.detail, 'Chơi: ', '')) = g.name
SET l.game_id = g.id
WHERE l.game_id IS NULL;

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
