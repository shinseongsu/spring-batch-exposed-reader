CREATE TABLE orders (
    id     BIGINT AUTO_INCREMENT PRIMARY KEY,
    status VARCHAR(10) NOT NULL,
    amount BIGINT      NOT NULL
);

CREATE TABLE settlements (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    fee      BIGINT NOT NULL
);
