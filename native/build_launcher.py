"""Rebuild the embedded universal main program of KVMFuse.app."""
import base64
import gzip
from pathlib import Path
import subprocess
import tempfile
import textwrap

NATIVE = Path(__file__).resolve().parent
INSTALLER = NATIVE.parent / "Install-KVM.command"
BEGIN = "# BEGIN GENERATED LAUNCHER"
END = "# END GENERATED LAUNCHER"

with tempfile.TemporaryDirectory() as folder:
    program = Path(folder) / "iKVM"
    subprocess.run([
        "clang", "-arch", "arm64", "-arch", "x86_64", "-mmacosx-version-min=11.0",
        "-Os", "-Wall", "-Wextra", "-Werror", "-o", str(program), str(NATIVE / "launcher.c"),
    ], check=True)
    encoded = base64.b64encode(gzip.compress(program.read_bytes(), mtime=0)).decode()

script = INSTALLER.read_text()
start = script.index(BEGIN) + len(BEGIN)
end = script.index(END, start)
payload = "\n".join([
    "  base64 -D <<'APP_EXEC' | gzip -dc > \"$stage/Contents/MacOS/iKVM\"",
    textwrap.fill(encoded, 76),
    "APP_EXEC",
])
INSTALLER.write_text(script[:start] + "\n" + payload + "\n" + script[end:])
