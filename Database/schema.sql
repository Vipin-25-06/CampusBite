CREATE DATABASE IF NOT EXISTS campusbite_db;

USE campusbite_db;

-- Run this file in MySQL Workbench first.
CREATE DATABASE IF NOT EXISTS campusbite_db;
USE campusbite_db;

CREATE TABLE IF NOT EXISTS students (
    student_id INT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    username VARCHAR(50) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL
);

CREATE TABLE IF NOT EXISTS food_items (
    food_id INT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    available BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS orders (
    order_id INT PRIMARY KEY AUTO_INCREMENT,
    student_id INT NOT NULL,
    token_no VARCHAR(20) UNIQUE,
    total_amount DECIMAL(10,2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ordered_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (student_id) REFERENCES students(student_id)
);

CREATE TABLE IF NOT EXISTS order_items (
    order_item_id INT PRIMARY KEY AUTO_INCREMENT,
    order_id INT NOT NULL,
    food_id INT NOT NULL,
    quantity INT NOT NULL,
    unit_price DECIMAL(10,2) NOT NULL,
    FOREIGN KEY (order_id) REFERENCES orders(order_id),
    FOREIGN KEY (food_id) REFERENCES food_items(food_id)
);

-- Do not duplicate sample menu items if the script is run twice.
INSERT INTO food_items (name, price, available)
SELECT 'Veg Burger', 50.00, TRUE WHERE NOT EXISTS (SELECT 1 FROM food_items WHERE name='Veg Burger');
INSERT INTO food_items (name, price, available)
SELECT 'Samosa', 20.00, TRUE WHERE NOT EXISTS (SELECT 1 FROM food_items WHERE name='Samosa');
INSERT INTO food_items (name, price, available)
SELECT 'Sandwich', 45.00, TRUE WHERE NOT EXISTS (SELECT 1 FROM food_items WHERE name='Sandwich');
INSERT INTO food_items (name, price, available)
SELECT 'Cold Coffee', 60.00, TRUE WHERE NOT EXISTS (SELECT 1 FROM food_items WHERE name='Cold Coffee');
USE campusbite_db;

SHOW TABLES;

SELECT * FROM food_items;