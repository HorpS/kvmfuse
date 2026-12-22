"""Compile the Java 8 desktop client and embed it in both single-file installers."""
import argparse
import base64
from pathlib import Path
import subprocess
import tempfile
import textwrap
from zipfile import ZipFile, ZIP_DEFLATED, ZipInfo

APP = Path(__file__).resolve().parent
ROOT = APP.parent
WINDOWS = ROOT / "windows"


def compile_app(classes, args):
    sources = [str(path) for path in sorted(APP.glob("*.java"))]
    if args.ecj:
        compiler = [args.java, "-jar", args.ecj, "-1.8"]
    else:
        compiler = [args.javac, "--release", "8"]
    subprocess.run([*compiler, "-encoding", "UTF-8", "-d", str(classes), *sources], check=True)


def zip_entry(archive, name, contents):
    info = ZipInfo(name, (2026, 1, 1, 0, 0, 0))
    info.compress_type = ZIP_DEFLATED
    archive.writestr(info, contents)


def encode(data):
    return base64.b64encode(data).decode("ascii")


def embed_mac(jar):
    installer = ROOT / "Install-KVM.command"
    source = installer.read_text()
    begin = "# BEGIN GENERATED DESKTOP APP"
    end = "# END GENERATED DESKTOP APP"
    start = source.index(begin) + len(begin)
    finish = source.index(end, start)
    payload = "\n".join([
        "  base64 -D <<'DESKTOP_APP' > \"$stage/Contents/Resources/iKVM.jar\"",
        textwrap.fill(encode(jar), 76),
        "DESKTOP_APP",
        "  base64 -D <<'APP_ICON' > \"$stage/Contents/Resources/KVMFuse.icns\"",
        textwrap.fill(encode((APP / "icon.icns").read_bytes()), 76),
        "APP_ICON",
    ])
    installer.write_text(source[:start] + "\n" + payload + "\n" + source[finish:])


def embed_windows(jar):
    runtime = (WINDOWS / "runtime.ps1").read_text()
    launcher = (WINDOWS / "launch.ps1").read_text().replace("# @RUNTIME_FUNCTIONS@", runtime)
    setup = (WINDOWS / "setup.ps1").read_text().replace("# @RUNTIME_FUNCTIONS@", runtime)
    setup = setup.replace("@JAR_BASE64@", encode(jar)).replace("@LAUNCHER_BASE64@", encode(launcher.encode("utf-8")))
    setup = setup.replace("@ICON_BASE64@", encode((APP / "icon.ico").read_bytes()))
    bootstrap = (
        '@echo off\nsetlocal DisableDelayedExpansion\n'
        'set "IKVM_INSTALL_SELF=%~f0"\n'
        '"%SystemRoot%\\System32\\WindowsPowerShell\\v1.0\\powershell.exe" -NoProfile -ExecutionPolicy Bypass '
        '-Command "$text=[IO.File]::ReadAllText($env:IKVM_INSTALL_SELF); $marker=\'##IKVM-POWERSHELL##\'; '
        '$start=$text.LastIndexOf($marker); if($start -lt 0){throw \'Installer payload missing\'}; '
        '& ([scriptblock]::Create($text.Substring($start+$marker.Length)))"\n'
        'set "ikvm_exit=%ERRORLEVEL%"\nif not "%ikvm_exit%"=="0" pause\n'
        'exit /b %ikvm_exit%\n##IKVM-POWERSHELL##\n'
    )
    (ROOT / "Install-KVM.cmd").write_bytes((bootstrap + setup).replace("\n", "\r\n").encode("utf-8"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--javac", default="javac", help="JDK 9+ compiler")
    parser.add_argument("--ecj", help="Optional Java 8-compatible Eclipse compiler JAR")
    parser.add_argument("--java", default="java", help="Java executable used with ECJ")
    parser.add_argument("--jar", type=Path, help="Optional separate copy of the compiled application")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as folder:
        work = Path(folder)
        classes = work / "classes"
        classes.mkdir()
        compile_app(classes, args)
        jar = work / "iKVM.jar"
        with ZipFile(jar, "w") as archive:
            zip_entry(archive, "META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\r\nMain-Class: Kvm\r\n\r\n")
            zip_entry(archive, "icon.png", (APP / "icon.png").read_bytes())
            zip_entry(archive, "keyboard-fix.dylib", (APP / "keyboard-fix.dylib").read_bytes())
            for path in sorted(classes.rglob("*.class")):
                zip_entry(archive, path.relative_to(classes).as_posix(), path.read_bytes())
        data = jar.read_bytes()
        embed_mac(data)
        embed_windows(data)
        if args.jar:
            args.jar.write_bytes(data)


if __name__ == "__main__":
    main()
