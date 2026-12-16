"""List untranslated UI resources and literal CJK candidates without changing user content."""
import csv
import re
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

writer = csv.writer(sys.stdout)
writer.writerow(['type', 'module', 'source', 'identifier_or_line', 'preview'])
for root in sorted(Path('.').glob('*/src/main')):
    module = root.parts[0]
    def values(folder):
        for file in (root/'res'/folder).glob('*.xml'):
            for entry in ET.parse(file).getroot():
                if entry.tag not in ('string', 'plurals', 'string-array') or entry.get('translatable') == 'false':
                    continue
                yield (entry.tag, entry.get('name')), file, ''.join(entry.itertext()).strip()
    spanish = {key for key, _, _ in values('values-es')}
    for key, file, text in values('values'):
        if key not in spanish:
            writer.writerow(['fallback-es',module,str(file),key[1],text[:150]])
    for file in sorted(root.rglob('*.kt')):
        for line, source in enumerate(file.read_text().splitlines(),1):
            if source.strip().startswith(('//','/*','*')): continue
            if re.search(r'"[^"]*[一-鿿ぁ-ヿ]',source.split('//')[0]):
                writer.writerow(['review-literal',module,str(file),line,source.strip()[:150]])
