"""Check the self-contained project site at its GitHub Pages subpath."""

from html.parser import HTMLParser
from pathlib import Path
import re
import json
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
site = root / "website"
base = "https://balus13.github.io/CacheOnCue/"
html = (site / "index.html").read_text()
js = (site / "app.js").read_text()
css = (site / "style.css").read_text()


class Page(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = set()
        self.links = []
        self.canonical = None

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == "img":
            assert (a.get("alt") or "").strip(), f"Missing alt text for {a.get('src')}"
        if "id" in a:
            assert a["id"] not in self.ids
            self.ids.add(a["id"])
        if a.get("rel") == "canonical":
            self.canonical = a["href"]
        for k in ("src", "href"):
            if k in a:
                self.links.append(a[k])


page = Page()
page.feed(html)
proof = "google894946c9698f79ff.html"
assert (site / proof).read_bytes() == f"google-site-verification: {proof}".encode()
assert (
    '<meta name="msvalidate.01" content="BF1578060BD1ED88D799F20CC7F4C7D8" />' in html
)
assert page.canonical == base and base + "share.png" in html
assert ET.parse(site / "sitemap.xml").findtext(".//{*}loc") == base
assert "Sitemap: " + base + "sitemap.xml" in (site / "robots.txt").read_text()
assert base in (root / "README.md").read_text()
for target in page.links + re.findall(r'url\(["\x27]?([^"\x27)]+)', css):
    if target.startswith("#"):
        assert target[1:] in page.ids, target
    elif not target.startswith("https://"):
        assert Path(target).name == target and (site / target).is_file(), target
for name in ("java", "kotlin", "python", "go", "csharp", "typescript"):
    ET.parse(site / (name + ".svg"))
for name in ("stack", "logo", "github"):
    ET.parse(site / (name + ".svg"))
data = json.loads(
    re.search(r'<script type="application/ld\+json">(.*?)</script>', html, re.S)[1]
)
assert len(data["programmingLanguage"]) == 6
assert "v" + data["version"] in html
assert "go/v2@v" + (root / "go/VERSION").read_text().strip() in js
assert "chatgpt.site" not in html + js + css
for item in site.iterdir():
    assert item.is_file() and not item.is_symlink() and not item.name.startswith("."), (
        item
    )
    assert item.suffix in {
        ".js",
        ".css",
        ".svg",
        ".html",
        ".txt",
        ".woff2",
        ".xml",
        ".png",
    }, item
print("PASS Pages assets, links, metadata and six SDKs")
