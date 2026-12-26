"""Exercise a first-time installation without downloading or installing system software."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile

INSTALLER = Path(__file__).resolve().parents[1] / "Install-KVM.command"
X64_URL = "https://javadl.oracle.com/webapps/download/AutoDL?BundleId=123_abcdef"
MOCK = r'''
import os
from pathlib import Path
import shutil
import sys

name = Path(sys.argv[0]).name
args = sys.argv[1:]
root = Path(os.environ["IKVM_TEST_ROOT"])
x64_url = os.environ["IKVM_TEST_X64_URL"]
jre = root / "jre"
with (root / "calls").open("a") as log:
    log.write(name + "\n")

if name == "uname":
    print("arm64")
elif name == "arch":
    sys.exit(not (root / "rosetta").exists())
elif name == "softwareupdate":
    assert args == ["--install-rosetta"]
    (root / "rosetta").touch()
elif name == "curl":
    output = Path(args[args.index("-o") + 1])
    if "https://www.java.com/en/download/manual.jsp" in args:
        output.write_text(f"""<h2>Version 8 Update 513</h2>
        <a href="{x64_url}" title="Download Java for macOS">macOS x64</a>
        <a href="https://javadl.oracle.com/webapps/download/AutoDL?BundleId=456_abcdef">macOS ARM64</a>""")
    else:
        assert x64_url in args
        output.write_bytes(b"disk image")
elif name == "hdiutil":
    if args[0] == "attach":
        mount = Path(args[args.index("-mountpoint") + 1])
        (root / "mount").write_text(str(mount))
        pkg = mount / "Java 8 Update 513.app/Contents/Resources/JavaAppletPlugin.pkg"
        pkg.parent.mkdir(parents=True)
        pkg.touch()
    else:
        assert args[0] == "detach"
        shutil.rmtree(Path(args[1]) / "Java 8 Update 513.app")
elif name == "pkgutil":
    assert args[0] == "--check-signature"
    assert Path(args[1]).name == "JavaAppletPlugin.pkg"
    print("Status: signed by a developer certificate issued by Apple for distribution")
    if not os.environ.get("IKVM_TEST_BAD_SIGNATURE"):
        print("1. Developer ID Installer: Oracle America, Inc. (VB5E2TV963)")
    else:
        print("1. Developer ID Installer: Other Company (AAAAAAAAAA)")
elif name == "sudo":
    if os.environ.get("IKVM_TEST_REMOVE"):
        Path(os.environ["IKVM_TEST_REMOVE"]).unlink()
    assert args[0] == "/usr/sbin/installer" and args[1] == "-pkg"
    assert args[3:] == ["-target", "/"]
    (jre / "bin").mkdir(parents=True, exist_ok=True)
    (jre / "lib/security").mkdir(parents=True, exist_ok=True)
    for name in ("java", "javaws", "jcontrol", "jjs"):
        program = jre / "bin" / name
        program.write_text("#!/bin/sh\nexit 0\n")
        program.chmod(0o700)
    (jre / "release").write_text('JAVA_VERSION="1.8.0_513"\nOS_ARCH="x86_64"\n')
    (jre / "lib/security/java.security").write_text("jdk.tls.disabledAlgorithms=SSLv3, TLS_RSA_*\n")
else:
    raise AssertionError(name)
'''


def setup(root):
    root.mkdir()
    tools = root / "tools"
    tools.mkdir()
    mock = tools / "mock"
    mock.write_text(f"#!{sys.executable}\n" + MOCK)
    mock.chmod(0o700)
    for name in ("uname", "arch", "softwareupdate", "curl", "hdiutil", "pkgutil", "sudo"):
        (tools / name).symlink_to(mock)
    home = root / "home"
    home.mkdir()
    launcher = root / "Install iKVM.command"
    # Change only the tool search path and Java location in this private test copy.
    source = INSTALLER.read_text().replace("export PATH=/usr/bin:/bin:/usr/sbin:/sbin",
                                          f'export PATH="{tools}:/usr/bin:/bin:/usr/sbin:/sbin"')
    source = source.replace("/Library/Internet Plug-Ins/JavaAppletPlugin.plugin/Contents/Home",
                            str(root / "jre"))
    launcher.write_text(source)
    launcher.chmod(0o700)
    env = dict(os.environ, HOME=str(home), ZDOTDIR=str(home),
               IKVM_TEST_ROOT=str(root), IKVM_TEST_X64_URL=X64_URL)
    return launcher, home, env


def run(launcher, env, answer="", valid=True):
    result = subprocess.run([launcher], input=answer, env=env, text=True,
                            capture_output=True, timeout=30)
    assert (result.returncode == 0) == valid, (result.stdout, result.stderr)
    return result.stdout


def copies():
    return set(Path("/tmp").glob("kvmfuse-setup.*"))


before = copies()
with tempfile.TemporaryDirectory() as folder:
    root = Path(folder)
    fresh = root / "fresh"
    launcher, home, env = setup(fresh)
    assert "Setup complete" in run(launcher, env, "yes\n")
    calls = (fresh / "calls").read_text().splitlines()
    assert calls.count("softwareupdate") == 1
    assert calls.count("curl") == 2
    assert calls.count("sudo") == 1
    assert calls.count("hdiutil") == 2
    assert not Path((fresh / "mount").read_text()).parent.exists()
    assert (home / ".local/bin/kvm").read_bytes() == launcher.read_bytes()
    assert (home / ".local/bin/jsec").read_bytes() == launcher.read_bytes()
    assert "already installed" in run(launcher, env)
    assert (fresh / "calls").read_text().splitlines().count("sudo") == 1
    assert (home / ".zshrc").read_text().count("export PATH") == 1

    # The installed command can run setup again on itself.
    installed = home / ".local/bin/kvm"
    result = subprocess.run([installed, "install"], env=env, text=True, capture_output=True, timeout=30)
    assert result.returncode == 0 and "Setup complete" in result.stdout, (result.stdout, result.stderr)
    assert installed.read_bytes() == launcher.read_bytes()

    # A previously installed ARM runtime or an obsolete TLS policy is replaced.
    release = fresh / "jre/release"
    release.write_text(release.read_text().replace('OS_ARCH="x86_64"', 'OS_ARCH="aarch64"'))
    assert "Setup complete" in run(launcher, env, "yes\n")
    assert (fresh / "calls").read_text().splitlines().count("sudo") == 2
    (fresh / "jre/lib/security/java.security").write_text("jdk.tls.disabledAlgorithms=SSLv3\n")
    assert "Setup complete" in run(launcher, env, "yes\n")
    assert (fresh / "calls").read_text().splitlines().count("sudo") == 3

    # The installer file may disappear while Java is being installed.
    moved = root / "moved"
    launcher, home, env = setup(moved)
    original = launcher.read_bytes()
    env["IKVM_TEST_REMOVE"] = str(launcher)
    assert "Setup complete" in run(launcher, env, "yes\n")
    assert not launcher.exists()
    assert (home / ".local/bin/kvm").read_bytes() == original
    assert (home / ".local/bin/jsec").read_bytes() == original

    # Without a file of its own, setup stops before it changes anything.
    piped = root / "piped"
    launcher, home, env = setup(piped)
    result = subprocess.run(["/bin/zsh", "-f"], input=launcher.read_text(), env=env, cwd=home, text=True,
                            capture_output=True, timeout=30)
    assert result.returncode != 0 and "cannot be piped" in result.stderr, (result.stdout, result.stderr)
    assert not (piped / "calls").exists() and not list(home.iterdir())

    rejected = root / "rejected"
    launcher, home, env = setup(rejected)
    (rejected / "rosetta").touch()
    run(launcher, env, "no\n", valid=False)
    assert "curl" not in (rejected / "calls").read_text()
    assert not (home / ".local/bin/kvm").exists()

    bad = root / "bad-signature"
    launcher, home, env = setup(bad)
    (bad / "rosetta").touch()
    env["IKVM_TEST_BAD_SIGNATURE"] = "1"
    run(launcher, env, "yes\n", valid=False)
    assert "sudo" not in (bad / "calls").read_text()
    assert not Path((bad / "mount").read_text()).parent.exists()
    assert not (home / ".local/bin/kvm").exists()

assert copies() == before
print("One-file installer checks passed")
