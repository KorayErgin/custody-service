"""Check the README inventory against the Java modules and bundled contracts."""
from pathlib import Path
import json
import re

root = Path(__file__).resolve().parent
doc = (root / "README.md").read_text()
backend = root / "custody-backend"
sources = backend / "src/main/java/studio/custody"
spec = json.loads((backend / "openapi.json").read_text())
operations = {method.upper() + " " + path for path, methods in spec["paths"].items()
              for method in methods if method in ("get", "post")}
documented = set(re.findall(r"^\| `((?:GET|POST) /v1/[^`]+)`", doc, re.M))
if operations != documented:
    raise SystemExit(f"API farkı {operations ^ documented}")

methods = []
for path in root.glob("custody-*/src/test/**/*.java"):
    source = path.read_text()
    annotations = r"@(?:Test|ParameterizedTest|RepeatedTest)\b"
    names = re.findall(annotations + r"[\s\S]*?\bvoid\s+(\w+)\(", source)
    if len(names) != len(re.findall(annotations, source)):
        raise SystemExit(f"Test ayrıştırılamadı {path.name}")
    for name in names:
        methods.append((path.stem, name))
        rows = re.findall(r"^\| (?:\w+ · )?`" + name + r"` \| [^|]+ \| [^|]+ \|$", doc, re.M)
        if not rows:
            raise SystemExit(f"Test tablosu eksik {path.stem}.{name}")

codes = re.findall(r"(\w+)\(Scope\.(\w+), Action\.(\w+)\)", (sources / "core/CustodyError.java").read_text())
for code, scope, action in codes:
    blocking = "Hayır" if scope == "MONITOR" else "Evet"
    if not any(line.startswith(f"| {scope} | {blocking} | {action} | ") and f"`{code}`" in line
               for line in doc.splitlines()):
        raise SystemExit(f"Hata kodu eşleşmiyor {code}")
events = json.loads((backend / "src/main/resources/vault-1.43.11.json").read_text())["events"]
event_section = doc.split("### Ripple olayları ve yerel aksiyonlar")[1].split("## Test kataloğu")[0]
for event in events:
    if not re.search(r"\b" + re.escape(event) + r"\b", event_section):
        raise SystemExit(f"Olay eksik {event}")
for link in re.findall(r"\]\(([^)]+)\)", doc):
    if not link.startswith(("#", "http")) and not (root / link).exists():
        raise SystemExit(f"Bağlantı eksik {link}")
print(f"PASS {len(operations)} API, {len(methods)} JUnit metodu, {len(codes)} hata, {len(events)} olay ve yerel dosya bağlantıları")
