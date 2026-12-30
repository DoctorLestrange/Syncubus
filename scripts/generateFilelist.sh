#!/bin/bash
set -euo pipefail

if [ "$#" -lt 2 ]; then
    echo "Usage: $0 <base_sha> <head_sha> [file...]" >&2
    exit 1
fi

BASE_SHA="$1"
HEAD_SHA="$2"
shift 2

python3 - "$BASE_SHA" "$HEAD_SHA" "$@" <<'PY' > changed_texts.txt
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

base_sha, head_sha, files = sys.argv[1], sys.argv[2], sys.argv[3:]
texts = []
for path in files:
    old_map = {}
    new_map = {}
    old_xml = subprocess.run(["git", "show", f"{base_sha}:{path}"], capture_output=True, text=True)
    if old_xml.returncode == 0:
        try:
            for elem in ET.fromstring(old_xml.stdout).findall("string"):
                name = elem.attrib.get("name")
                if name:
                    old_map[name] = "".join(elem.itertext())
        except ET.ParseError:
            pass
    new_xml = subprocess.run(["git", "show", f"{head_sha}:{path}"], capture_output=True, text=True)
    if new_xml.returncode == 0:
        try:
            for elem in ET.fromstring(new_xml.stdout).findall("string"):
                name = elem.attrib.get("name")
                val = "".join(elem.itertext())
                if name and old_map.get(name) != val:
                    val = re.sub(r"%\d*\$?[sd]", "", val).replace('"', "").replace("\n", " ").replace("\r", " ").strip()
                    if val:
                        texts.append(val)
        except ET.ParseError:
            pass
print(" ; ".join(texts))
PY

cat changed_texts.txt