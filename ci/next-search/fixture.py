import shutil
import sqlite3
import sys

source, out = sys.argv[1:]
shutil.copyfile(source, out)
# Minimal synthetic rows: one nearby, one outside the post-pan viewport.
with sqlite3.connect(out) as db:
    db.executemany('''INSERT INTO places(id,name,category,city,street,house_number,lat,lon)
                      VALUES (?,?,?,?,?,?,?,?)''', [
        (901, 'QA Address Anchor', 'pharmacy', 'Tel Aviv', 'Herzl', '100', 32.081, 34.781),
        (902, 'QA Local Cafe', 'cafe', 'Tel Aviv', 'Herzl', '101', 32.081, 34.7812),
        (903, 'QA Distant Cafe', 'cafe', 'Haifa', 'QA North', '101', 32.81, 35.00),
    ])
    db.execute("INSERT INTO places_fts(places_fts) VALUES ('rebuild')")
    db.execute('INSERT INTO places_rtree SELECT id,lat,lat,lon,lon FROM places WHERE id >= 901')
    assert db.execute('PRAGMA integrity_check').fetchone() == ('ok',)
    assert db.execute("SELECT rowid FROM places_fts WHERE places_fts MATCH 'cafe' ORDER BY rowid").fetchall() == [(3,), (902,), (903,)]
