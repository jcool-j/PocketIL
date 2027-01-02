-- Optional in new directory packages. Mapped house numbers identify tagged
-- objects, including building centroids. No point guarantees an entrance.
CREATE TABLE addresses (
    id INTEGER PRIMARY KEY,
    street TEXT NOT NULL,
    house_number TEXT NOT NULL,
    city TEXT,
    lat REAL NOT NULL CHECK(lat BETWEEN -90 AND 90),
    lon REAL NOT NULL CHECK(lon BETWEEN -180 AND 180),
    estimated INTEGER NOT NULL CHECK(estimated IN (0, 1))
);
CREATE VIRTUAL TABLE addresses_fts USING fts5(
    street, city, content='addresses', content_rowid='id',
    tokenize='unicode61 remove_diacritics 1'
);
