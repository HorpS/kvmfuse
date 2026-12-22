# KVMFuse

A remote server console launcher for macOS and 64-bit Windows. Supports Insyde Java iKVM, Supermicro (ATEN iKVM), Quanta and other AMI MegaRAC JViewer BMCs, Dell iDRAC, and other compatible Java Web Start remote console applications. Select a downloaded JNLP, review the management address, and open the console through the correct Java Web Start runtime. The newest compatible console launch file in Downloads is selected automatically, regardless of its name or extension (for example `launch.jnlp (1)`, `viewer.jnlp.txt`, or `jviewer` with no extension).

<p align="center"><img src="app/preview.png" alt="KVMFuse on macOS" width="500"></p>

## Setup

| Platform | Installer |
| --- | --- |
| macOS (Intel and Apple silicon) | [Install-KVM.zip](https://github.com/HorpS/kvmfuse/releases/latest/download/Install-KVM.zip) |
| Windows 10/11 (Intel or AMD x64), Windows 11 (ARM64) | [Install-KVM-Windows.zip](https://github.com/HorpS/kvmfuse/releases/latest/download/Install-KVM-Windows.zip) |

Extract the archive and double-click `Install-KVM.command` on macOS or `Install-KVM.cmd` on Windows. Setup checks for a compatible Intel Oracle Java 8 runtime with Java Web Start, downloads and verifies the official installer when needed, and installs the desktop launcher and command-line shortcuts. Apple silicon Macs also require Rosetta, which setup installs when needed. Windows 11 on ARM uses its built-in x64 emulation for Java and the viewer.

When a dependency is missing, follow the Apple license prompt where applicable, confirm the applicable [Oracle Java SE license](https://www.java.com/otnlicense/), and approve administrator access if prompted. Business users need the appropriate Oracle Java license. A compatible installed Java runtime is reused.

On macOS, open **KVMFuse** in your user Applications folder. On Windows, use the **KVMFuse** desktop or Start menu shortcut. For an update, run the latest installer again. Setup recognises the earlier RackPorter and iKVM Launcher installations.

The launcher was developed with Oracle Java 8u513. Insyde uses a viewer-specific AES-256 compatibility policy. Supermicro (ATEN) and AMI MegaRAC viewers, including Quanta, use a legacy BMC policy that allows TLS 1.0/1.1 and RSA key exchange in the viewer process only. Dell and other Java Web Start applications use regular Java security settings. Windows support is available as a preview. Live BMC console sessions on Windows and Oracle Java installation on Windows on ARM remain unverified.

## Usage

Download a fresh JNLP from a BMC you administer, then open **KVMFuse** and click **Open console**. Use **Browse** to choose a specific file or **Latest download** to select the newest one. Verify the displayed management address before confirming. The launcher validates the JNLP, shows the viewer and management address, and requests the exact installed Intel Java runtime. Other Java Web Start viewers can be selected manually. Keep the launcher open while the console runs.

If Java blocks a trusted site, use **Add Java exception** or **Java settings**. The command-line alternatives are available in a new terminal window.

| Command | Action |
| --- | --- |
| `kvm` | Open the latest matching download after confirmation |
| `kvm "/path/to/launch.jnlp"` | Choose one file explicitly |
| `kvm check` | Test the file and Java compatibility offline |
| `kvm add` | Review the latest file's HTTPS site and confirm a Java exception |
| `kvm add bmc.example:8443` | Review a specific host and port |
| `jsec` | Open the Java Control Panel |
| `kvm help` | List the commands |

## macOS keyboard compatibility

For Insyde viewers, the macOS launcher includes a small Java VM agent that automatically compensates for the keyboard lock LED memory-management defect in the inspected Insyde 2.5.14 macOS native library. It recognizes that specific build and adjusts one library import at runtime. The fix runs automatically during the usual `kvm` launch and requires no additional setup. The agent source is in [native/hid_fix.c](native/hid_fix.c); maintainers can regenerate the embedded payload with `python3 native/build_hid_fix.py` and the Xcode command line tools.

The Supermicro (ATEN) viewer reads the keyboard lock lights and exits if macOS denies it Input Monitoring access, for example when its window regains focus after opening virtual media. For these viewers KVMFuse loads a second agent that reports no keyboard to that code instead, so the console stays open. No permission is needed. Without it the viewer cannot read the Mac's Caps Lock state, so use Shift for capitals. The source is in [native/keyboard_fix.c](native/keyboard_fix.c); maintainers can rebuild it with `python3 native/build_keyboard_fix.py`, then run `python3 app/build.py`.

## macOS Retina display

Java 8 misreads the Retina scale on current macOS (it compares screen numbers through `-[NSNumber pointerValue]`, which now returns zero), so its windows are drawn at low resolution and stretched. The KVMFuse window loads a small Java VM agent that restores the expected value in the launcher process only. Its source is in [native/retina_fix.m](native/retina_fix.m); maintainers can regenerate the embedded payload with `python3 native/build_retina_fix.py`.

## Security

- Obtain JNLP files only from trusted management interfaces. The launcher checks the descriptor format and restricts standard viewer JARs and native libraries to the same management origin. Supermicro and some AMI/Quanta firmware publish an `http://` codebase; such viewers are accepted, shown with their `http://` address, and download over unencrypted HTTP. Java downloads executable code and native libraries from the BMC. Check the publisher and certificate prompts. File validation cannot establish the safety of that code.
- The Insyde compatibility setting permits legacy RSA AES-256 CBC and, if requested for virtual media, RSA AES-128 CBC in the viewer process tree. These suites lack forward secrecy. The Supermicro and AMI/Quanta legacy setting also permits TLS 1.0 and 1.1 in the viewer process tree; RC4, 3DES, and other disabled algorithms remain disabled. The installed Java security policy stays unchanged. See [Oracle's release notes](https://www.oracle.com/java/technologies/javase/8u481-relnotes.html).
- Use `kvm add` only if your organization allows it and Java blocks a trusted site. Close the Java Control Panel before adding an exception. Exceptions persist for the current Java user and may let applications run that would otherwise be blocked. Use `jsec` → **Security → Edit Site List** to remove them.
- Treat launch files, Java logs and terminal output as sensitive. The filter for session values is best effort. Temporary launcher files are removed on normal exit. Java Web Start may keep its own cache.
- The repository contains no Java runtime, vendor viewer binaries, live connection files, or exception list. The embedded compatibility agent is built from the included source.

## Offline tests

The desktop app source is in [app/](app/), and the Windows bootstrap source is in [windows/](windows/). Run `python3 app/build.py` with a JDK that supports `javac --release 8` to rebuild the app and both installer payloads.

With Python 3, run `python3 tests/installer.py` to exercise first-time dependency installation, signature checks, and repeat installs using simulated system tools. With the x64 Java 8 runtime installed, run `python3 tests/offline.py` to verify command setup, launch validation, Java Web Start runtime selection with competing JRE entries, and the embedded agent with a temporary home directory and synthetic launch files.

The Windows CI workflow compiles the Java 8 application and runs the offline launcher and PowerShell installer checks on Windows x64 and Windows 11 ARM64, using x64 Java on both.

## Uninstall

On macOS, remove `~/Applications/KVMFuse.app` and the installed `kvm` and `jsec` scripts in `~/.local/bin`. On Windows, remove the KVMFuse shortcuts and `%LOCALAPPDATA%\Programs\KVMFuse` (or the previous `RackPorter` or `Insyde-iKVM` directory for upgraded installations). Review the corresponding shell PATH entries and saved Java site exceptions separately.

## License

The source code is available under the [MIT License](LICENSE). Oracle Java and vendor viewers are governed by their respective licenses. The launcher downloads Java from Oracle and the viewer from the user’s management interface.
