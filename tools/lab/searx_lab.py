"""Run from the SearXNG checkout in an isolated Python environment with its dependencies."""
from pathlib import Path
import os
import secrets
import sqlite3
import tempfile
import urllib.request

from lxml import html
import yaml

SOURCES = {
    "Docs": "https://docs.searxng.org/dev/search_api.html",
    "Protocol": "https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization",
}


def run(root):
    settings = yaml.safe_load(Path("searx/settings.yml").read_text())
    settings["search"]["formats"] = ["json", "html"]
    settings["server"].update(secret_key=secrets.token_hex(32), bind_address="127.0.0.1", port=18888)
    settings["engines"] = []
    database = root / "docs.db"
    connection = sqlite3.connect(database)
    try:
        connection.execute("CREATE TABLE docs(title TEXT,url TEXT,content TEXT)")
        for name, url in SOURCES.items():
            with urllib.request.urlopen(url, timeout=20) as response:
                doc = html.fromstring(response.read(4 * 1024 * 1024))
            connection.execute("INSERT INTO docs VALUES(?,?,?)", (
                doc.findtext(".//title"), url, " ".join(doc.xpath("//p//text()"))[:650]))
            settings["engines"].append(dict(
                name=name, engine="sqlite", shortcut=name.lower(), categories=["general"],
                result_type="MainResult", database=str(database),
                query_str="SELECT title,url,content FROM docs WHERE "
                          "(title LIKE :wildcard OR content LIKE :wildcard) AND url='" + url + "'"))
        connection.commit()
    finally:
        connection.close()
    config = root / "settings.yml"
    config.write_text(yaml.safe_dump(settings))
    os.environ["SEARXNG_SETTINGS_PATH"] = str(config)
    from searx.webapp import app
    app.run(host="127.0.0.1", port=18888, use_reloader=False, debug=False)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        run(Path(folder))
