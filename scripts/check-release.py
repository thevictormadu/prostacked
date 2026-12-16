"""Check the descriptor in the actual Marketplace upload, after Gradle patches it."""
import io
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile


def check_release(tag):
    files = list(Path("build/distributions").glob("*.zip"))
    if len(files) != 1:
        raise SystemExit(f"Expected one plugin archive, found {files}")
    archive = files[0]
    if archive.name != f"prostacked-{tag.removeprefix('v')}.zip":
        raise SystemExit(f"Tag {tag} does not match {archive.name}")
    with ZipFile(archive) as bundle:
        jar = bundle.read(f"prostacked/lib/{archive.stem}.jar")
    with ZipFile(io.BytesIO(jar)) as plugin:
        descriptor = ET.fromstring(plugin.read("META-INF/plugin.xml"))
    if descriptor.findtext("id") != "dev.prostacked":
        raise SystemExit("Unexpected plugin ID")
    if "v" + descriptor.findtext("version", "") != tag:
        raise SystemExit(f"Packaged plugin version does not match {tag}")
    if not descriptor.findtext("change-notes", "").strip():
        raise SystemExit("Missing Marketplace release notes")
    print(f"Verified {archive.name} for dev.prostacked")


if __name__ == "__main__":
    check_release(sys.argv[1])
