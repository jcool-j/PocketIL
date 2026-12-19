"""Build one empty vector tile for the Android emulator, without national data."""
import gzip
from pathlib import Path
import struct
import sys

# MVT layer "test", extent 4096, version 2, zero features.
tile = bytes.fromhex("1a0b 0a04 74657374 288020 7802")
# PMTiles v3 root directory: one entry for z0, run length 1, offset zero.
directory = gzip.compress(bytes([1, 0, 1, len(tile), 1]), mtime=0)
metadata = gzip.compress(b'{"vector_layers":[{"id":"test","fields":{}}]}', mtime=0)
meta_offset = 127 + len(directory)
tile_offset = meta_offset + len(metadata)
header = b"PMTiles\x03" + struct.pack(
    "<11Q", 127, len(directory), meta_offset, len(metadata),
    tile_offset, 0, tile_offset, len(tile), 1, 1, 1,
)
header += bytes([1, 2, 1, 1, 0, 0]) + struct.pack(
    "<iiiiBii", -1800000000, -850000000, 1800000000, 850000000, 0, 0, 0,
)
assert len(header) == 127
Path(sys.argv[1]).write_bytes(header + directory + metadata + tile)
