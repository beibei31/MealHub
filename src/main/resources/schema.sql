CREATE TABLE IF NOT EXISTS voucher_order (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    voucher_id BIGINT NOT NULL,
    status INT NOT NULL,
    create_time TIMESTAMP NOT NULL,
    CONSTRAINT uk_user_voucher UNIQUE (user_id, voucher_id)
);

CREATE TABLE IF NOT EXISTS voucher (
    id BIGINT PRIMARY KEY,
    title VARCHAR(128) NOT NULL,
    stock INT NOT NULL,
    price INT NOT NULL
);

INSERT INTO voucher (id, title, stock, price) VALUES
(1, 'Lunch Coupon 20', 500, 2000),
(2, 'Dinner Coupon 30', 300, 3000)
ON DUPLICATE KEY UPDATE
    title = VALUES(title),
    stock = VALUES(stock),
    price = VALUES(price);
