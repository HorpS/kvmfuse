import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.Security;
import java.util.*;
import org.w3c.dom.Document;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Cross-platform tests for the desktop launcher's core, with no BMC or GUI required. */
public final class KvmOfflineTest {
    private static final String DOC = "<jnlp codebase=\"https://bmc.example:8443/\">"
        + "<information><title>Insyde Java iKVM Viewer</title></information>"
        + "<resources><j2se version=\"1.6.0+\" initial-heap-size=\"32M\"/><jar href=\"iKVM.jar\"/></resources>"
        + "<resources os=\"Windows\" arch=\"amd64\"><nativelib href=\"libwin_x86_64.jar\"/></resources>"
        + "<resources os=\"Mac OS X\" arch=\"x86_64\"><nativelib href=\"libmac_x86_64.jar\"/></resources>"
        + "<application-desc main-class=\"tw.com.insyde.ikvm.KVMMain\"><argument>bmc.example</argument>"
        + "<argument>2</argument><argument>1</argument><argument>5902</argument><argument>627</argument><argument>en</argument></application-desc></jnlp>";

    private static final String DELL = "<jnlp codebase=\"https://bmc.example:443/\">"
        + "<information><title>Virtual Console Client</title><vendor>Dell Inc.</vendor>"
        + "<icon href=\"https://bmc.example/logo.png\"/><shortcut online=\"true\"/></information>"
        + "<application-desc main-class=\"com.avocent.idrac.kvm.Main\"><argument>ip=bmc.example</argument>"
        + "<argument>kmport=5900</argument><argument>vport=5900</argument></application-desc>"
        + "<security><all-permissions/></security>"
        + "<resources><j2se version=\"1.6+\"/><jar href=\"https://bmc.example/software/avctKVM.jar\" main=\"true\"/></resources>"
        + "<resources os=\"Windows\" arch=\"amd64\"><nativelib href=\"/software/avctKVMIOWin64.jar\"/></resources>"
        + "<resources os=\"Mac OS X\" arch=\"x86_64\"><nativelib href=\"/software/avctKVMIOMac64.jar\"/></resources></jnlp>";

    private static final String AMI = "<jnlp codebase=\"https://bmc.example:8443/Java\">"
        + "<information><title>JViewer</title><vendor>American Megatrends, Inc.</vendor></information>"
        + "<resources><j2se version=\"1.5* 1.6*\"/></resources>"
        + "<resources><j2se version=\"1.5+\"/><jar href=\"release/JViewer.jar\"/></resources>"
        + "<resources><j2se version=\"1.5+\"/><jar href=\"release/JViewer-SOC.jar\"/></resources>"
        + "<resources os=\"Windows\" arch=\"amd64\"><nativelib href=\"release/Win64.jar\"/></resources>"
        + "<resources os=\"Mac OS X\" arch=\"x86_64\"><nativelib href=\"release/Mac64.jar\"/></resources>"
        + "<application-desc><argument>-hostname</argument><argument>bmc.example</argument>"
        + "<argument>-kvmport</argument><argument>7578</argument></application-desc></jnlp>";

    private static final String SUPERMICRO = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<jnlp spec=\"1.0+\" codebase=\"http://bmc.example:80/\">"
        + "<information><title>ATEN Java iKVM Viewer</title><vendor>ATEN</vendor><description>Java Web Start Application</description></information>"
        + "<security><all-permissions/></security>"
        + "<resources><property name=\"jnlp.packEnabled\" value=\"true\"/>"
        + "<j2se version=\"1.6.0+\" initial-heap-size=\"128M\" max-heap-size=\"128M\" java-vm-args=\"-XX:PermSize=32M -XX:MaxPermSize=32M\"/>"
        + "<jar href=\"iKVM__V1.69.38.0x0.jar\" download=\"eager\" main=\"true\"/></resources>"
        + "<resources os=\"Windows\" arch=\"x86\"><nativelib href=\"libwin_x86__V1.0.5.jar\" download=\"eager\"/></resources>"
        + "<resources os=\"Windows\" arch=\"amd64\"><nativelib href=\"libwin_x86_64__V1.0.5.jar\" download=\"eager\"/></resources>"
        + "<resources os=\"Mac OS X\" arch=\"x86_64\"><nativelib href=\"libmac_x86_64__V1.0.5.jar\" download=\"eager\"/></resources>"
        + "<application-desc main-class=\"tw.com.aten.ikvm.KVMMain\"><argument>bmc.example</argument><argument>user</argument>"
        + "<argument>secret</argument><argument>null</argument><argument>63630</argument><argument>63631</argument>"
        + "<argument>0</argument><argument>0</argument><argument>1</argument><argument>5900</argument><argument>623</argument>"
        + "</application-desc></jnlp>";

    private static final String QUANTA = AMI.replace("https://bmc.example:8443/Java", "http://bmc.example/Java")
        .replace("American Megatrends, Inc.", "Quanta Computer Inc.");

    private static void verify(boolean condition) {
        if (!condition) throw new AssertionError("Unexpected result");
    }

    private static void reject(Path file, String invalid) throws Exception {
        Files.write(file, invalid.getBytes(UTF_8));
        try { Kvm.validate(file, true); }
        catch (Exception expected) { return; }
        throw new AssertionError("Accepted invalid JNLP");
    }

    /** Certificate memory, archive names and library extraction for viewers opened without Web Start. */
    private static void directLaunch(Path work) throws Exception {
        Path store = work.resolve("certificates.txt");
        System.setProperty("kvmfuse.certificates", store.toString());
        try {
            Kvm.checkPin("https://bmc.example:443", "aa11");
            Kvm.checkPin("https://bmc.example:443", "AA11");
            Kvm.checkPin("https://other.example:443", "bb22");
            verify(Files.readAllLines(store, UTF_8).equals(Arrays.asList("https://bmc.example:443 aa11", "https://other.example:443 bb22")));
            boolean refused = false;
            try { Kvm.checkPin("https://bmc.example:443", "cc33"); }
            catch (java.io.IOException expected) { refused = expected.getMessage().contains("changed"); }
            verify(refused);
            verify(Files.readAllLines(store, UTF_8).size() == 2);
        } finally {
            System.clearProperty("kvmfuse.certificates");
        }

        org.w3c.dom.Element archive = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .newDocument().createElement("jar");
        archive.setAttribute("href", "liblinux.jar");
        verify(Kvm.archiveName(archive, true).equals("liblinux.jar"));
        archive.setAttribute("version", "1.0.5");
        verify(Kvm.archiveName(archive, true).equals("liblinux__V1.0.5.jar"));
        verify(Kvm.archiveName(archive, false).equals("liblinux.jar"));

        Path jar = work.resolve("native.jar");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
            for (String name : Arrays.asList("META-INF/skip.dll", "../../libouter.jnilib", "viewer.dll", "readme.txt")) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(1);
                zip.closeEntry();
            }
        }
        // Entries must land in the target folder whatever path they claim.
        verify(Kvm.extractLibraries(jar, work) == 2);
        verify(Files.exists(work.resolve("libouter.jnilib")) && Files.exists(work.resolve("viewer.dll")));
        verify(!Files.exists(work.resolve("skip.dll")) && !Files.exists(work.resolve("readme.txt")));
        verify(Kvm.explain("connect timed out").startsWith("Can't reach the BMC"));
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("ikvm-test-");
        try {
            Path file = work.resolve("launch.jnlp");
            Files.write(file, DOC.getBytes(UTF_8));
            Kvm.Launch launch = Kvm.validate(file, true);
            verify(launch.site.equals("https://bmc.example:8443") && launch.kvmPort == 5902 && launch.mediaPort == 627 && launch.media);
            verify(Kvm.validate(file, false).site.equals(launch.site));
            Path arbitrary = work.resolve("live viewer (1).JNLP");
            Path unrelated = work.resolve("random.jnlp");
            Files.write(arbitrary, DOC.getBytes(UTF_8));
            Files.write(unrelated, "<jnlp><information><title>Unrelated</title></information></jnlp>".getBytes(UTF_8));
            Files.setLastModifiedTime(file, FileTime.fromMillis(100000));
            Files.setLastModifiedTime(arbitrary, FileTime.fromMillis(200000));
            Files.setLastModifiedTime(unrelated, FileTime.fromMillis(300000));
            verify(Kvm.latest(work, true).file.equals(arbitrary));
            verify(Kvm.latest(work, false).file.equals(arbitrary));
            Files.delete(arbitrary);
            Files.delete(unrelated);
            // Launch files saved under unusual names, or with no extension at all, are still found.
            long stamp = 400000;
            for (String name : Arrays.asList("launch.jnlp (1)", "viewer.jnlp.txt", "jviewer", "launch-3F2A.xml", "Remote Console")) {
                Path odd = work.resolve(name);
                String body = name.startsWith("Remote") ? "\ufeff<?xml version=\"1.0\"?>\n<!-- BMC -->\n" + SUPERMICRO.substring(SUPERMICRO.indexOf("<jnlp")) : SUPERMICRO;
                Files.write(odd, body.getBytes(UTF_8));
                Files.setLastModifiedTime(odd, FileTime.fromMillis(stamp += 1000));
                Path notes = work.resolve("notes.txt");
                Files.write(notes, "not a launch file".getBytes(UTF_8));
                Files.setLastModifiedTime(notes, FileTime.fromMillis(stamp + 500));
                verify(Kvm.latest(work, true).file.equals(odd));
                verify(Kvm.validate(odd, false).legacyTls);
                Files.delete(odd);
                Files.delete(notes);
            }
            Path partial = work.resolve("launch.jnlp.crdownload");
            Files.write(partial, SUPERMICRO.getBytes(UTF_8));
            Files.setLastModifiedTime(partial, FileTime.fromMillis(stamp + 5000));
            verify(Kvm.latest(work, true).file.equals(file));
            Files.delete(partial);
            Path pinned = work.resolve("pinned.jnlp");
            Kvm.writePinned(launch, pinned, "1.8.0_513");
            Document doc = Kvm.parse(Files.readAllBytes(pinned));
            verify(doc.getElementsByTagName("j2se").item(0).getAttributes().getNamedItem("version").getNodeValue().equals("1.8.0_513"));
            verify(doc.getElementsByTagName("j2se").item(0).getAttributes().getNamedItem("initial-heap-size").getNodeValue().equals("32M"));
            verify(doc.getElementsByTagName("resources").item(0).getAttributes().getNamedItem("arch").getNodeValue().equals("amd64 x86_64"));
            verify(doc.getElementsByTagName("argument").item(5).getTextContent().equals("en"));
            verify(doc.getElementsByTagName("nativelib").getLength() == 2);
            verify(Kvm.sameSite("https://bmc.example/", "https://bmc.example:443"));
            verify(!Kvm.sameSite("https://other.example", "https://bmc.example:443"));
            Path deployment = Files.createTempDirectory("kvm-exceptions-");
            Path sites = deployment.resolve("security/exception.sites");
            Path settings = deployment.resolve("deployment.properties");
            try {
                verify(Kvm.exceptionState(deployment, "https://bmc.example:443") == Kvm.Listed.NO);
                Files.createDirectories(sites.getParent());
                Files.write(sites, "https://bmc.example/\r\nhttp://old.example:80\r\n".getBytes("UTF-8"));
                verify(Kvm.exceptionState(deployment, "https://bmc.example:443") == Kvm.Listed.YES);
                verify(Kvm.exceptionState(deployment, "http://bmc.example:80") == Kvm.Listed.NO);
                Files.write(settings, "deployment.user.security.exception.sites=/elsewhere\n".getBytes("UTF-8"));
                verify(Kvm.exceptionState(deployment, "https://bmc.example:443") == Kvm.Listed.UNKNOWN);
            } finally {
                for (Path path : new Path[]{sites, sites.getParent(), settings, deployment}) Files.deleteIfExists(path);
            }
            reject(file, DOC.replace("https://bmc", "https://other"));
            reject(file, DOC.replace("libwin_x86_64.jar", "external.jar"));
            reject(file, DOC.replace("version=\"1.6.0+\"", "version=\"1.6.0+\" java-vm-args=\"unsafe\""));
            reject(file, DOC.replace("<argument>1</argument>", "<argument>3</argument>"));
            reject(file, "<!DOCTYPE jnlp [<!ENTITY foo SYSTEM 'file:///etc/passwd'>]>" + DOC);
            Files.write(file, DOC.replace("<j2se version=\"1.6.0+\" initial-heap-size=\"32M\"/>", "").getBytes(UTF_8));
            Kvm.writePinned(Kvm.validate(file, true), pinned, "1.8.0_513");
            verify(Kvm.parse(Files.readAllBytes(pinned)).getElementsByTagName("j2se").getLength() == 1);

            // Standard viewers keep the vendor arguments and use the regular Java security policy.
            for (String descriptor : Arrays.asList(DELL, AMI)) {
                Files.write(file, descriptor.getBytes(UTF_8));
                Kvm.Launch standard = Kvm.validate(file, true);
                verify(!standard.insyde && standard.console && standard.kvmPort > 0);
                verify(Kvm.validate(file, false).site.equals(standard.site));
                Kvm.writePinned(standard, pinned, "1.8.0_513");
                doc = Kvm.parse(Files.readAllBytes(pinned));
                for (int i = 0; i < doc.getElementsByTagName("j2se").getLength(); i++) {
                    verify(doc.getElementsByTagName("j2se").item(i).getAttributes().getNamedItem("version").getNodeValue().equals("1.8.0_513"));
                }
                verify(doc.getElementsByTagName("shortcut").getLength() == 0);
                verify(doc.getElementsByTagName("icon").getLength() == 0);
                verify(Arrays.equals(Files.readAllBytes(file), descriptor.getBytes(UTF_8)));
            }
            for (String descriptor : Arrays.asList(SUPERMICRO, QUANTA, AMI)) {
                Files.write(file, descriptor.getBytes(UTF_8));
                Kvm.Launch legacy = Kvm.validate(file, true);
                verify(!legacy.insyde && legacy.console && legacy.legacyTls);
                Kvm.writePinned(legacy, pinned, "1.8.0_513");
                verify(Kvm.parse(Files.readAllBytes(pinned)).getElementsByTagName("j2se").item(0)
                    .getAttributes().getNamedItem("java-vm-args") == null);
                String pinnedText = new String(Files.readAllBytes(pinned), UTF_8);
                verify(!pinnedText.contains("heap-size"));
            }
            Files.write(file, SUPERMICRO.getBytes(UTF_8));
            verify(Kvm.validate(file, false).site.equals("http://bmc.example:80"));
            verify(Kvm.validate(file, false).vendor.equals("Supermicro · ATEN"));
            Files.write(file, QUANTA.getBytes(UTF_8));
            verify(Kvm.validate(file, false).vendor.equals("Quanta · AMI"));
            Files.write(file, AMI.getBytes(UTF_8));
            verify(Kvm.validate(file, false).vendor.equals("AMI MegaRAC"));
            Files.write(file, DELL.getBytes(UTF_8));
            verify(Kvm.validate(file, false).vendor.equals("Dell iDRAC"));
            Files.write(file, DELL.getBytes(UTF_8));
            verify(!Kvm.validate(file, true).legacyTls);
            String legacyPolicy = Kvm.legacyPolicy();
            verify(!legacyPolicy.matches("(?s).*(TLSv1[,.\\s]|TLSv1\\.1|TLS_RSA_\\*).*") && legacyPolicy.startsWith("jdk.tls.disabledAlgorithms="));
            verify(Kvm.sameSite("http://bmc.example", "http://bmc.example:80"));
            verify(!Kvm.sameSite("https://bmc.example", "http://bmc.example:80"));
            reject(file, SUPERMICRO.replace("-XX:MaxPermSize=32M", "-javaagent:evil.jar"));
            reject(file, SUPERMICRO.replace("iKVM__V1.69.38.0x0.jar", "https://bmc.example/iKVM.jar"));
            reject(file, SUPERMICRO.replace("http://bmc.example:80/", "ftp://bmc.example/"));
            reject(file, DELL.replace("https://bmc.example/software/avctKVM.jar", "https://other.example/avctKVM.jar"));
            reject(file, DELL.replace("version=\"1.6+\"", "version=\"1.6+\" java-vm-args=\"-javaagent:unknown.jar\""));
            // A missing native library is a warning, because some viewers still open without it.
            Files.write(file, DELL.replace("arch=\"amd64\"", "arch=\"x86\"").getBytes(UTF_8));
            verify(Kvm.validate(file, true).warning.contains("no native library for Windows x64"));
            verify(Kvm.validate(file, false).warning.isEmpty());
            Files.write(arbitrary, DELL.getBytes(UTF_8));
            Files.write(unrelated, "<jnlp codebase=\"https://bmc.example/\"><information><title>Time Tracker</title></information><resources><jar href=\"timer.jar\"/></resources><application-desc/></jnlp>".getBytes(UTF_8));
            Files.setLastModifiedTime(pinned, FileTime.fromMillis(100000));
            Files.setLastModifiedTime(file, FileTime.fromMillis(100000));
            Files.setLastModifiedTime(arbitrary, FileTime.fromMillis(200000));
            Files.setLastModifiedTime(unrelated, FileTime.fromMillis(300000));
            verify(Kvm.latest(work, true).file.equals(arbitrary));
            verify(Kvm.latest(work, false).file.equals(arbitrary));
            directLaunch(work);
            String disabled = Security.getProperty("jdk.tls.disabledAlgorithms");
            if (disabled != null && disabled.contains("TLS_RSA_*")) {
                for (boolean media : Arrays.asList(true, false)) {
                    Path policy = work.resolve("viewer.security");
                    Files.write(policy, Kvm.policy(media).getBytes(UTF_8));
                    String executable = Kvm.WINDOWS ? "java.exe" : "java";
                    ProcessBuilder process = new ProcessBuilder(Kvm.JAVA_BIN.resolve(executable).toString(),
                        "-Djava.security.properties=" + policy.toUri().toASCIIString(), "-cp",
                        System.getProperty("java.class.path"), "Kvm", "--cipher-check", media ? "1" : "2");
                    Kvm.configureJava(process);
                    Kvm.run(process, null, System.out::println);
                }
            } else {
                System.out.println("TLS check skipped: this test runtime does not use Oracle's RSA wildcard policy.");
            }
            System.out.println("Desktop launcher offline checks passed.");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.list(work)) {
                for (Path file : (Iterable<Path>)files::iterator) Files.delete(file);
            }
            Files.delete(work);
        }
    }
}
