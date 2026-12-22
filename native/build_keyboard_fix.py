"""Rebuild the x86_64 Supermicro keyboard agent that app/build.py packs into the application."""
from pathlib import Path
import subprocess

NATIVE = Path(__file__).resolve().parent

subprocess.run([
    "clang", "-arch", "x86_64", "-mmacosx-version-min=10.15", "-dynamiclib",
    "-Os", "-Wall", "-Wextra", "-Werror", "-fvisibility=hidden",
    "-framework", "IOKit", "-framework", "CoreFoundation",
    "-Wl,-install_name,@rpath/kvmfuse-keyboard-fix.dylib",
    "-o", str(NATIVE.parent / "app" / "keyboard-fix.dylib"), str(NATIVE / "keyboard_fix.c"),
], check=True)
