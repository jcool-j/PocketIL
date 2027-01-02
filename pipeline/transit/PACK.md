# PocketIL transit generation, format 1

This is a local format and store contract, not a release or publication path.
`manifest_private.py --private-local-test FOLDER` requires one complete staged
directory, derives coverage and dense stop-count metadata from private schema-3
SQLite, and writes a new `generation.manifest`. It prints its SHA-256. The
reader must receive that SHA-256 from a trusted external catalog or a local
trusted test pin. It must never trust a digest supplied by an untrusted pack.

The manifest is ASCII with LF, a final newline and no blank lines. It starts:

```
PocketIL-Transit-Pack 1
timetable-schema 3
coverage YYYY-MM-DD YYYY-MM-DD
stops COUNT
```

Then one `file PATH BYTE_COUNT SHA256` line per regular file, sorted by exact
relative path. The fixed top-level component names are `timetable.sqlite`,
`fares.pifr`, `geometry.bin`, and `foot/` with the GraphHopper foot profile's
required files. An optional `foot/turn_costs` is accepted if listed and verified.
Extra files (including SQLite sidecars), symlinks and subdirectories are not
accepted. File hashes are over every byte and are checked in bounded chunks.
A signed or otherwise trusted catalog must publish the correct digest for each
eligible pack. Checksums do not prove that a producer assembled semantically
compatible files or had authority to distribute them.

Only a verified staging directory under app-private store control becomes a
named generation. The pointer switches through Android AtomicFile after all
checks pass. Old readers retain their directory. Rollback requires a trusted
prior digest and rechecks the retained pack before switching. The owner of the
store must serialize writers and keep staged and active files immutable for
readers. An interrupted activation can leave a complete orphan directory for
later cleanup without activating it. The production archive unpacker, trusted
catalog, semantic pack verification, storage budgets and active-reader-aware
cleanup policy are separate gates. Local checksum tests use synthetic bytes;
`geometry.bin`'s production encoding and shape reader are not implemented here.
