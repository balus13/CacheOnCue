"""Embed license files deterministically in each freshly compiled module."""
from pathlib import Path
import sys,zipfile
for path in sys.argv[1:]:
    with zipfile.ZipFile(path,'a') as z:
        for name in ['LICENSE','NOTICE']:
            info=zipfile.ZipInfo('META-INF/'+name,(2026,12,19,0,0,0))
            assert info.filename not in z.namelist()
            z.writestr(info,Path(name).read_bytes())
