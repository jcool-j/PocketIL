-- Synthetic records for a disposable copy of the app's test database only.
INSERT INTO addresses(street, house_number, city, lat, lon, estimated) VALUES
    ('רחוב המבחן', '10', 'עיר דוגמה', 32.0800, 34.7800, 0),
    ('רחוב המבחן', '12', 'עיר דוגמה', 32.0802, 34.7800, 1),
    ('רחוב המבחן', '14', 'עיר דוגמה', 32.0804, 34.7800, 0);
INSERT INTO addresses_fts(addresses_fts) VALUES('rebuild');
