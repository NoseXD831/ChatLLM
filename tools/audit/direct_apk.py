"""Validate the signed Android installable itself before distributing it on the web."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys


# https://developers.google.com/android/play-protect/warning-dev-guidance
# The website build also excludes broad file access and direct battery exemptions.
RESTRICTED = frozenset({
    "android.permission.BIND_ACCESSIBILITY_SERVICE",
    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
})


def sdk_tool(name):
    root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if root:
        candidates = [p for p in (Path(root) / "build-tools").glob(f"*/{name}")
                      if re.fullmatch(r"\d+(\.\d+)*", p.parent.name)]
        if candidates:
            return max(candidates, key=lambda p: tuple(map(int, p.parent.name.split("."))))
    path = shutil.which(name)
    if not path:
        raise RuntimeError(f"Missing Android SDK tool: {name}")
    return path


def inspect(apk):
    def run(tool, *args):
        return subprocess.check_output([sdk_tool(tool), *args], text=True)

    # Accessibility / notification services declare android:permission on a component.
    # Inspect the merged XML, not just 'aapt dump permissions'.
    manifest = run("aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    if "E: manifest" not in manifest or "E: application" not in manifest:
        raise ValueError(f"{apk}: manifest could not be verified")
    blocked = sorted(permission for permission in RESTRICTED if permission in manifest)
    if blocked:
        raise ValueError(f"{apk}: permissions outside the direct-download profile: {', '.join(blocked)}")
    run("zipalign", "-c", "-P", "16", "4", apk)
    certs = run("apksigner", "verify", "--print-certs", apk)
    digests = re.findall(r"certificate SHA-256 digest: ([0-9a-fA-F]{64})", certs)
    if not digests:
        raise ValueError(f"{apk}: cannot verify signing certificate")
    print(f"{apk}: verified signature, alignment and direct-download permissions")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apks", type=Path, nargs="+")
    try:
        for path in parser.parse_args().apks:
            inspect(path)
    except (ValueError, OSError, RuntimeError, subprocess.CalledProcessError) as exc:
        sys.exit(str(exc))
