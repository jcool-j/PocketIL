import re
import sys
import xml.etree.ElementTree as ET

root = ET.parse(sys.argv[1]).getroot()
mode, needle = sys.argv[2:]
# Read only visible text/accessibility labels. Match logical text after removing
# bidi isolate marks, which the actual RTL results presentation may add.
for node in root.iter('node'):
    text = '\n'.join(node.get(k, '') for k in ('text', 'content-desc'))
    text = re.sub('[\u200e\u200f\u202a-\u202e\u2066-\u2069]', '', text)
    if needle in text:
        if mode == 'point':
            coords = list(map(int, re.findall(r'\d+', node.attrib['bounds'])))
            if len(coords) != 4 or coords[0] >= coords[2] or coords[1] >= coords[3]:
                continue
            print((coords[0] + coords[2]) // 2, (coords[1] + coords[3]) // 2)
        sys.exit(0)
sys.exit(1)
