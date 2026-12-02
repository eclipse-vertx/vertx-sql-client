CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS vertx_test_vector (id SERIAL PRIMARY KEY, emb vector(3), notes TEXT);
INSERT INTO vertx_test_vector (emb, notes) VALUES ('[0.1,0.2,0.3]', 'float32');
INSERT INTO vertx_test_vector (emb, notes) VALUES (NULL, 'null');

CREATE TABLE IF NOT EXISTS vertx_test_halfvec (id SERIAL PRIMARY KEY, emb halfvec(3));
INSERT INTO vertx_test_halfvec (emb) VALUES ('[0.1,0.2,0.3]');

CREATE TABLE IF NOT EXISTS vertx_test_sparsevec (id SERIAL PRIMARY KEY, emb sparsevec(10));
INSERT INTO vertx_test_sparsevec (emb) VALUES ('{1:0.5,5:-0.25}/10');

CREATE TABLE IF NOT EXISTS vertx_test_bitvec (id SERIAL PRIMARY KEY, emb bit(8));
INSERT INTO vertx_test_bitvec (emb) VALUES (B'10110100');
