# Minimal offline PMTiles v3 archive containing one empty vector layer.
import struct, pathlib, gzip
directory = bytes([1, 0, 1, 13, 1])
metadata = b'{"vector_layers":[{"id":"test","fields":{}}]}'
tile = bytes.fromhex('1a0b 0a04 74657374 288020 7802')
assert len(tile) == 13
directory = gzip.compress(directory, mtime=0)
metadata = gzip.compress(metadata, mtime=0)
offset = 127 + len(directory) + len(metadata)
header = b'PMTiles\x03' + struct.pack('<11Q', 127,len(directory),127+len(directory),len(metadata),offset,0,offset,len(tile),1,1,1)
header += bytes([1,2,1,1,0,0]) + struct.pack('<iiiiBii', -1800000000,-850000000,1800000000,850000000,0,0,0)
assert len(header) == 127
pathlib.Path('sample.pmtiles').write_bytes(header + directory + metadata + tile)
