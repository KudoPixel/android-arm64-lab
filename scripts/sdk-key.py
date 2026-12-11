import sys
from pathlib import Path

listing = Path(sys.argv[1]).read_text()
wanted = set(sys.argv[2:])
versions = {}
for line in listing.splitlines():
    parts = [part.strip() for part in line.split("|")]
    if len(parts) >= 3 and parts[0] in wanted:
        versions[parts[0]] = parts[1]
missing = wanted - versions.keys()
if missing:
    raise SystemExit("Missing SDK packages: " + ", ".join(sorted(missing)))
for name in sorted(wanted):
    print(name + "|" + versions[name])
