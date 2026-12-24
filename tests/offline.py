"""Exercise the launcher without a network connection or real Java preferences."""
import base64
import gzip
import os
import plistlib
import re
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
MAC = ROOT / "Install-KVM.command"
JRE = Path("/Library/Internet Plug-Ins/JavaAppletPlugin.plugin/Contents/Home")
DOC = """<jnlp codebase="https://bmc.example:8443/">
  <information><title>Insyde Java iKVM Viewer</title></information>
  <resources><jar href="iKVM.jar"/><nativelib href="libmac_x86_64.jar"/></resources>
  <application-desc main-class="tw.com.insyde.ikvm.KVMMain">
    <argument>bmc.example</argument><argument>2</argument><argument>1</argument>
    <argument>5902</argument><argument>627</argument><argument>en</argument>
  </application-desc>
</jnlp>"""


def test_hid_agent(work):
    # Check that the actual single-file installer payload can load into Java 8.
    payload = MAC.read_text().split("<<'HID_FIX'", 1)[1].split("\n", 1)[1]
    payload = payload.split("\nHID_FIX\n", 1)[0]
    agent = work / "hid-fix.dylib"
    agent.write_bytes(gzip.decompress(base64.b64decode(payload)))
    result = subprocess.run([JRE / "bin/java", f"-agentpath:{agent}", "-version"],
                            capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, (result.stdout, result.stderr)



def test_runtime_selection(work):
    # Exercise the actual XSLT and Oracle's runtime selector against multiple JRE records.
    runtime = re.search(r'^JAVA_VERSION="(1\.8\.0_[0-9]+)"$',
                        (JRE / "release").read_text(), re.M)[1]
    stylesheet = work / "runtime.xsl"
    payload = MAC.read_text().split("<<'RUNTIME_XSL'\n", 1)[1].split("\nRUNTIME_XSL\n", 1)[0]
    stylesheet.write_text(payload)
    original = work / "original.jnlp"
    original.write_text(DOC.replace('<resources>', '<resources><j2se version="1.6.0+" initial-heap-size="32M" max-heap-size="128M"/>', 1))
    pinned = work / "pinned.jnlp"
    with pinned.open("w") as output:
        subprocess.run(["xsltproc", "--nonet", "--stringparam", "runtime", runtime,
                        stylesheet, original], check=True, stdout=output)
    old_doc = ET.parse(original).getroot()
    new_doc = ET.parse(pinned).getroot()
    assert [arg.text for arg in old_doc.findall("application-desc/argument")] == [arg.text for arg in new_doc.findall("application-desc/argument")]
    resources = new_doc.find("resources")
    assert resources.get("arch") == "x86_64"
    j2se = resources.find("j2se")
    assert j2se.attrib == {"version": runtime, "href": "http://java.sun.com/products/autodl/j2se",
                          "initial-heap-size": "32M", "max-heap-size": "128M"}
    assert new_doc.find("resources/jar").attrib == old_doc.find("resources/jar").attrib

    other = work / "other/bin/java"
    other.parent.mkdir(parents=True)
    other.symlink_to(JRE / "bin/java")
    js = work / "runtime-test.js"
    js.write_text("""var J = Java.type('com.sun.deploy.config.JREInfo');
var F = Java.type('com.sun.javaws.jnl.LaunchDescFactory');
var P = Java.type('java.util.Properties');
var S = Java.type('java.lang.System');
var props = new P();
var actual = S.getProperty('java.home') + '/bin/java';
var runtime = S.getProperty('java.version');
var newer = '1.8.0_' + (Number(runtime.split('_')[1]) + 2);
var other = S.getenv('IKVM_TEST_OTHER');
function add(i, path, version, arch) {
  var fields = {path:path, product:version, platform:'1.8', osarch:arch, osname:'Mac OS X',
                enabled:'true', registered:'true', location:'http://java.sun.com/products/autodl/j2se', args:''};
  Object.keys(fields).forEach(function(k) { props.setProperty('deployment.javaws.jre.'+i+'.'+k, fields[k]); });
}
add(0, actual, runtime, 'x86_64');
add(1, actual, runtime, 'aarch64'); // stale registration for the former ARM plug-in
add(2, other, newer, 'x86_64');
J.initialize(props, new P());
var base = new java.net.URL('https://bmc.example:8443/');
function select(file) {
  var data = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(file));
  return F.buildDescriptor(data, base, base).selectJRE(false);
}
if (String(select(S.getenv('IKVM_TEST_ORIGINAL')).getPath()) !== String(other)) throw Error('Competing runtime was not matched in the test');
var chosen = select(S.getenv('IKVM_TEST_PINNED'));
if (String(chosen.getPath()) !== String(actual) || String(chosen.getOSArch()) !== 'x86_64') throw Error('Incorrect runtime selected');
""")
    env = dict(os.environ, IKVM_TEST_OTHER=str(other), IKVM_TEST_ORIGINAL=str(original),
               IKVM_TEST_PINNED=str(pinned))
    result = subprocess.run([JRE / "bin/jjs", "-cp", f'{JRE}/lib/deploy.jar:{JRE}/lib/javaws.jar', js],
                            env=env, capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, (result.stdout, result.stderr)


def test(home, command, exceptions):
    env = dict(os.environ, HOME=str(home), ZDOTDIR=str(home))

    def run(*args, answer="", valid=True):
        p = subprocess.run([*command, *args], input=answer, capture_output=True,
                           text=True, timeout=30, env=env)
        assert (p.returncode == 0) == valid, (args, p.stdout, p.stderr)
        return p.stdout

    run("install")
    app_dir = home / "Applications/KVMFuse.app"
    for old_name, old_id in (("iKVM Launcher.app", "com.horps.ikvm-launcher"),
                             ("RackPorter.app", "com.horps.rackporter")):
        legacy = home / "Applications" / old_name
        app_dir.rename(legacy)
        plist = legacy / "Contents/Info.plist"
        plist.write_text(plist.read_text().replace("com.horps.kvmfuse", old_id))
        (legacy / "Contents/Resources/KVMFuse.icns").unlink()
        run("install")
        assert not legacy.exists()
        assert "com.horps.kvmfuse" in (app_dir / "Contents/Info.plist").read_text()
    run("install")
    assert (home / ".zshrc").read_text().count("export PATH") == 1
    assert (home / ".local/bin/jsec").read_bytes() == MAC.read_bytes()
    assert (home / ".local/bin/kvm").read_bytes() == MAC.read_bytes()
    app = app_dir / "Contents"
    assert (app / "MacOS/iKVM").is_file()
    jar = app / "Resources/iKVM.jar"
    with (app / "Info.plist").open("rb") as metadata:
        assert plistlib.load(metadata)["CFBundleIconFile"] == "KVMFuse.icns"
    assert (app / "Resources/KVMFuse.icns").read_bytes() == (ROOT / "app/icon.icns").read_bytes()
    with ZipFile(jar) as archive:
        assert archive.read("icon.png") == (ROOT / "app/icon.png").read_bytes()
    keyboard = home / "keyboard-fix.dylib"
    with ZipFile(jar) as archive:
        keyboard.write_bytes(archive.read("keyboard-fix.dylib"))
    loaded = subprocess.run(["/usr/bin/arch", "-x86_64", JRE / "bin/java", f"-agentpath:{keyboard}", "-version"],
                            env=env, capture_output=True, text=True, timeout=30)
    assert loaded.returncode == 0, loaded.stderr
    retina = app / "Resources/retina-fix.dylib"
    assert retina.is_file() and b"-agentpath:%s/Resources/retina-fix.dylib" in (app / "MacOS/iKVM").read_bytes()
    # A native, signed and readable bundle, so macOS and Spotlight treat it as a normal app.
    assert (app / "MacOS/iKVM").read_bytes()[:4] == b"\xca\xfe\xba\xbe"
    assert (app / "MacOS/iKVM").stat().st_mode & 0o777 == 0o755
    signed = subprocess.run(["/usr/bin/codesign", "--verify", "--strict", app_dir], capture_output=True, text=True)
    assert signed.returncode == 0, signed.stderr
    loaded = subprocess.run(["/usr/bin/arch", "-x86_64", JRE / "bin/java", f"-agentpath:{retina}", "-version"],
                            env=env, capture_output=True, text=True, timeout=30)
    assert loaded.returncode == 0, loaded.stderr
    result = subprocess.run([JRE / "bin/java", "-jar", jar, "--cli", "help"],
                            env=env, capture_output=True, text=True, timeout=30)
    assert result.returncode == 0 and "kvm" in result.stdout, (result.stdout, result.stderr)
    command = [home / ".local/bin/kvm"]

    file = home / "Downloads/live viewer (1).JNLP"
    file.parent.mkdir()
    file.write_text(DOC)
    older = file.parent / "launch.jnlp"
    older.write_text(DOC.replace("bmc.example", "old.example"))
    unrelated = file.parent / "newer.jnlp"
    unrelated.write_text("<jnlp><information><title>Unrelated</title></information></jnlp>")
    for path, timestamp in ((older, 100), (file, 200), (unrelated, 300)):
        os.utime(path, (timestamp, timestamp))
    assert "kvm add" in run("help")
    checked = run("check")
    assert f"Selected file: {file.name}" in checked
    assert "Requested Oracle Java" in checked and "Intel x86_64" in checked and "passed" in checked
    assert "passed" in run("check", str(file))
    odd = file.parent / "viewer.jnlp (2).txt"
    odd.write_text(DOC)
    assert "passed" in run("check", str(odd))
    odd.unlink()
    older.unlink()
    unrelated.unlink()
    assert "Run viewer code from https://bmc.example:8443" in run(answer="n\n")
    run("add", answer="n\n")
    assert not exceptions.exists()
    run("add", answer="y\n")
    assert exceptions.read_text().splitlines() == ["https://bmc.example:8443"]
    assert "Already listed" in run("add")
    exceptions.write_text("https://existing.example")
    run("add", "second.example", answer="y\n")
    assert exceptions.read_text().splitlines() == [
        "https://existing.example", "https://second.example:443"]
    run("add", "http://legacy.example", answer="y\n")
    assert exceptions.read_text().splitlines()[-1] == "http://legacy.example:80"
    assert "Already listed" in run("add", "http://legacy.example:80")
    for value in ("ftp://bmc.example", "*.example", "host:65536", "a.example/path"):
        run("add", value, valid=False)
    for invalid in (
        DOC.replace("https://bmc", "https://other"),
        DOC.replace("libmac_x86_64.jar", "external.jar"),
        DOC.replace("</resources>", '<extension href="other.jnlp"/></resources>'),
        DOC.replace("</resources>", '<java java-vm-args="extra"/></resources>'),
        DOC.replace("<jnlp ", '<jnlp href="other.jnlp" '),
        "<!DOCTYPE jnlp>" + DOC,
    ):
        file.write_text(invalid)
        run("check", valid=False)
    file.write_text(DOC.replace("<argument>1</argument>", "<argument>2</argument>"))
    assert "passed" in run("check")
    file.write_text("""<jnlp codebase="https://bmc.example/">
      <information><title>Virtual Console Client</title><vendor>Dell Inc.</vendor></information>
      <resources><j2se version="1.6+"/><jar href="https://bmc.example/software/avctKVM.jar"/></resources>
      <resources os="Mac OS X" arch="x86_64"><nativelib href="/software/avctKVMIOMac64.jar"/></resources>
      <application-desc main-class="com.avocent.idrac.kvm.Main"><argument>ip=bmc.example</argument></application-desc>
    </jnlp>""")
    standard = run("check")
    assert "Virtual Console Client" in standard and "Java Web Start descriptor check passed" in standard
    assert "Java cipher check passed" not in standard
    assert "Java Web Start descriptor check passed" in run("check", str(file))
    original = home / ".local/bin/kvm"
    original.write_text("unrelated program\n")
    command = [MAC]
    run("install", valid=False)
    assert original.read_text() == "unrelated program\n"


with tempfile.TemporaryDirectory() as folder:
    root = Path(folder)
    test_hid_agent(root)
    test_runtime_selection(root)
    mac = root / "Mac home"
    mac.mkdir()
    test(mac, [MAC], mac / "Library/Application Support/Oracle/Java/Deployment/security/exception.sites")
    print("macOS offline checks passed")
