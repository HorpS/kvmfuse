import java.io.*;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.lang.reflect.InvocationTargetException;
import java.security.MessageDigest;
import java.security.Security;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.function.Consumer;
import java.util.jar.*;
import java.util.stream.*;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.*;
import javax.swing.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.xpath.*;
import org.w3c.dom.*;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;
import static java.nio.charset.StandardCharsets.*;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Desktop and command-line launcher for Java remote consoles. */
public final class Kvm {
    static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    static final Path HOME = Paths.get(System.getProperty("user.home"));
    static final Path JAVA_HOME = Paths.get(System.getProperty("java.home"));
    static final Path JAVA_BIN = JAVA_HOME.resolve("bin");
    static final int MAX_JNLP_BYTES = 1024 * 1024;
    static final String RSA = "TLS_RSA_WITH_AES_";
    static final String[] RULES = {
        "boolean(/jnlp[starts-with(@codebase,'https://') and not(@href) and information/title='Insyde Java iKVM Viewer' and count(//jar)=1 and resources/jar[@href='iKVM.jar']])",
        "boolean(/jnlp[count(//application-desc)=1 and application-desc[@main-class='tw.com.insyde.ikvm.KVMMain' and argument[2]='2' and (argument[3]='1' or argument[3]='2') and count(argument)=6]])",
        "boolean(/jnlp[not(//extension | //installer-desc | //applet-desc | //component-desc | //java | //jre | //update | //icon | //shortcut | //association | //related-content | //@java-vm-args | //@xml:base)])",
        "boolean(/jnlp[not(//*[@href and not(self::jar or self::nativelib)]) and not(//nativelib[not(parent::resources) or not(@href='libwin_x86.jar' or @href='libwin_x86_64.jar' or @href='liblinux_x86.jar' or @href='liblinux_x86_64.jar' or @href='libmac_x86_64.jar')])])",
        "boolean(/jnlp[not(//property[not((@name='jnlp.packEnabled' or @name='jnlp.versionEnabled') and (@value='true' or @value='false'))]) and not(//resources/*[not(self::j2se or self::jar or self::nativelib or self::property)])])",
    };

    static final class Launch {
        final Path file;
        final byte[] contents;
        final String site;
        final String title;
        final boolean insyde;
        final boolean console;
        final int kvmPort;
        final int mediaPort;
        final boolean media;
        /** ATEN (Supermicro) and AMI MegaRAC (Quanta) viewers need the legacy BMC TLS policy. */
        final boolean legacyTls;
        /** Short vendor name for display, such as "Supermicro · ATEN". */
        String vendor = "Java console";
        /** Problem that does not stop the launch, or empty. */
        String warning = "";

        Launch(Path file, byte[] contents, String site, String title, boolean insyde,
                boolean console, int kvmPort, int mediaPort, boolean media) {
            this(file, contents, site, title, insyde, console, kvmPort, mediaPort, media, false);
        }

        Launch(Path file, byte[] contents, String site, String title, boolean insyde,
                boolean console, int kvmPort, int mediaPort, boolean media, boolean legacyTls) {
            this.file = file;
            this.contents = contents;
            this.site = site;
            this.title = title;
            this.insyde = insyde;
            this.console = console;
            this.kvmPort = kvmPort;
            this.mediaPort = mediaPort;
            this.media = media;
            this.legacyTls = legacyTls;
        }
    }

    static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }

    static Path downloads() {
        String path = System.getenv("IKVM_DOWNLOADS");
        return path == null || path.isEmpty() ? HOME.resolve("Downloads") : Paths.get(path);
    }

    static Launch latest(Path dir, boolean windows) throws Exception {
        require(Files.isDirectory(dir), "Downloads folder not found. Choose a JNLP file.");
        Launch fallback = null;
        try (Stream<Path> entries = Files.list(dir)) {
            Iterator<Path> candidates = entries.filter(Kvm::looksLikeJnlp)
                .sorted(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed())
                .iterator();
            while (candidates.hasNext()) {
                try {
                    Launch launch = validate(candidates.next(), windows);
                    if (launch.console) return launch;
                    if (fallback == null) fallback = launch;
                } catch (Exception ignored) { }
            }
        }
        // A valid Web Start application whose title names no console is still offered for confirmation.
        if (fallback != null) return fallback;
        throw new IOException("No compatible console JNLP found. Download a fresh console file or choose one manually.");
    }

    /**
     * Browsers and BMCs save launch files under many names: launch.jnlp, jviewer.jnlp (1), viewer.jnlp.txt,
     * launch.jnlp.xml, or a bare name with no extension. Accept any small regular file whose name mentions
     * JNLP or whose content starts a jnlp document.
     */
    static boolean looksLikeJnlp(Path path) {
        try {
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (name.startsWith(".") || !Files.isRegularFile(path, NOFOLLOW_LINKS)) return false;
            if (name.endsWith(".crdownload") || name.endsWith(".part") || name.endsWith(".download")) return false;
            long size = Files.size(path);
            if (size == 0 || size >= MAX_JNLP_BYTES) return false;
            if (name.contains("jnlp")) return true;
            byte[] head = new byte[(int) Math.min(size, 4096)];
            int read = 0;
            try (InputStream stream = Files.newInputStream(path, READ, NOFOLLOW_LINKS)) {
                for (int count; read < head.length && (count = stream.read(head, read, head.length - read)) > 0; ) read += count;
            }
            String text = new String(head, 0, read, ISO_8859_1).replace("\u0000", "").toLowerCase(Locale.ROOT);
            return text.matches("(?s)\\A(\u00ef\u00bb\u00bf|\u00fe\u00ff|\u00ff\u00fe)?\\s*(<\\?xml[^>]*>\\s*)?(<!--.*?-->\\s*)*<jnlp[\\s>].*");
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }

    static Launch latest() throws Exception {
        return latest(downloads(), WINDOWS);
    }

    static Document parse(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setExpandEntityReferences(false);
        factory.setXIncludeAware(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler() {
            public void error(SAXParseException error) throws SAXException { throw error; }
            public void fatalError(SAXParseException error) throws SAXException { throw error; }
        });
        try {
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch (SAXException error) {
            throw new IOException("Invalid JNLP document.");
        }
    }

    static int port(String text) throws IOException {
        require(text.matches("[0-9]{1,5}"), "Invalid port in launch file.");
        int value = Integer.parseInt(text);
        require(value > 0 && value <= 65535, "Invalid port in launch file.");
        return value;
    }

    static String origin(URI uri) throws IOException {
        return origin(uri, false);
    }

    /** Many Supermicro and older AMI/Quanta BMCs write an http:// codebase even when browsed over HTTPS. */
    static String origin(URI uri, boolean allowHttp) throws IOException {
        String host = uri.getHost();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean http = allowHttp && "http".equals(scheme);
        require(("https".equals(scheme) || http) && host != null && uri.getUserInfo() == null
                && host.matches("[A-Za-z0-9.-]+") && !host.startsWith(".")
                && !host.endsWith(".") && !host.contains(".."), "Expected a valid HTTPS management address.");
        int value = uri.getPort() < 0 ? (http ? 80 : 443) : port(Integer.toString(uri.getPort()));
        return (http ? "http://" : "https://") + host.toLowerCase(Locale.ROOT) + ":" + value;
    }

    static String site(URI uri) throws IOException {
        String origin = origin(uri);
        require(uri.getQuery() == null && uri.getFragment() == null
                && ("".equals(uri.getPath()) || "/".equals(uri.getPath())), "Expected a root HTTPS address.");
        return origin;
    }

    static byte[] snapshot(Path file) throws IOException {
        require(Files.isRegularFile(file, NOFOLLOW_LINKS), "Choose a regular JNLP file.");
        try (InputStream stream = Files.newInputStream(file, READ, NOFOLLOW_LINKS);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                require(bytes.size() + count < MAX_JNLP_BYTES, "JNLP file is too large.");
                bytes.write(buffer, 0, count);
            }
            return bytes.toByteArray();
        }
    }

    static Launch validate(Path file, boolean windows) throws Exception {
        Path path = file.toAbsolutePath();
        byte[] bytes = snapshot(path);
        Document doc = parse(bytes);
        XPath xpath = XPathFactory.newInstance().newXPath();
        String title = xpath.evaluate("/jnlp/information/title", doc).replaceAll("[\\p{Cntrl}]", " ").trim();
        String mainClass = xpath.evaluate("/jnlp/application-desc/@main-class", doc);
        if (title.equals("Insyde Java iKVM Viewer") || mainClass.equals("tw.com.insyde.ikvm.KVMMain")) {
            return validateInsyde(path, bytes, doc, xpath, windows);
        }
        return validateStandard(path, bytes, doc, xpath, windows, title, mainClass);
    }

    private static Launch validateInsyde(Path path, byte[] bytes, Document doc, XPath xpath,
            boolean windows) throws Exception {
        for (String rule : RULES) {
            require("true".equals(xpath.evaluate(rule, doc)), "Unsupported Insyde launch descriptor or resource.");
        }
        String nativeLibrary = windows ? "libwin_x86_64.jar" : "libmac_x86_64.jar";
        require("true".equals(xpath.evaluate("boolean(//nativelib[@href='" + nativeLibrary + "'])", doc)),
                "The launch file does not include the required Intel 64-bit viewer library.");
        URI base = new URI(xpath.evaluate("/jnlp/@codebase", doc));
        String origin = site(base);
        String args = "/jnlp/application-desc/argument";
        require(base.getHost().equalsIgnoreCase(xpath.evaluate(args + "[1]", doc)), "Mismatched management address.");
        Launch launch = new Launch(path, bytes, origin, "Insyde Java iKVM Viewer", true, true,
                port(xpath.evaluate(args + "[4]", doc)), port(xpath.evaluate(args + "[5]", doc)),
                "1".equals(xpath.evaluate(args + "[3]", doc)));
        launch.vendor = "Insyde iKVM";
        return launch;
    }

    /** Support ordinary Java Web Start applications without the Insyde-specific TLS or native patch. */
    private static Launch validateStandard(Path path, byte[] bytes, Document doc, XPath xpath,
            boolean windows, String title, String mainClass) throws Exception {
        String structure = "boolean(/jnlp[count(//application-desc)=1 and application-desc and count(resources/jar)>0"
                + " and not(//extension | //installer-desc | //applet-desc | //component-desc | //@xml:base)"
                + " and not(//resources/*[not(self::j2se or self::java or self::jar or self::nativelib or self::property or self::package)])"
                + " and not(//jar[not(parent::resources)] | //nativelib[not(parent::resources)])])";
        require("true".equals(xpath.evaluate(structure, doc)), "Unsupported Java Web Start application descriptor.");
        require(!title.isEmpty(), "The JNLP does not identify the application.");
        NodeList vmArgs = (NodeList) xpath.evaluate("//@java-vm-args", doc, XPathConstants.NODESET);
        for (int i = 0; i < vmArgs.getLength(); i++) {
            // Supermicro sets -XX:PermSize/-XX:MaxPermSize; only memory sizing is accepted, and it is dropped at launch.
            for (String arg : vmArgs.item(i).getNodeValue().trim().split("\\s+")) {
                require(arg.isEmpty() || arg.matches("-XX:(Max)?PermSize=[0-9]{1,5}[kKmMgG]?|-X(ms|mx|ss)[0-9]{1,5}[kKmMgG]?"),
                        "Unsupported Java options in the JNLP.");
            }
        }
        URI base = new URI(xpath.evaluate("/jnlp/@codebase", doc));
        require(base.getQuery() == null && base.getFragment() == null, "Unexpected management codebase.");
        String origin = origin(base, true);
        String vendor = xpath.evaluate("/jnlp/information/vendor", doc);
        StringBuilder identity = new StringBuilder(title).append(' ').append(mainClass);
        NodeList archives = (NodeList) xpath.evaluate("//jar | //nativelib", doc, XPathConstants.NODESET);
        boolean nativeLibraries = false;
        boolean compatibleNative = false;
        boolean compatibleJar = false;
        for (int i = 0; i < archives.getLength(); i++) {
            Element archive = (Element) archives.item(i);
            String href = archive.getAttribute("href");
            require(!href.isEmpty(), "Missing Java resource address.");
            URI resource;
            try { resource = base.resolve(new URI(href)); }
            catch (URISyntaxException error) { throw new IOException("Invalid Java resource address."); }
            require(resource.getFragment() == null && origin(resource, true).equals(origin),
                    "Java resources must be served by the displayed management address.");
            identity.append(' ').append(resource.getPath());
            boolean compatible = compatibleResources((Element) archive.getParentNode(), windows);
            if (archive.getTagName().equals("nativelib")) {
                nativeLibraries = true;
                compatibleNative |= compatible;
            } else {
                compatibleJar |= compatible;
            }
        }
        require(compatibleJar, "This viewer has no Java application archive for this system.");
        boolean console = identity.toString().toLowerCase(Locale.ROOT)
                .matches("(?s).*(kvm|console|viewer|ipmi|idrac|ilo|remote display).*");
        NodeList arguments = (NodeList) xpath.evaluate("/jnlp/application-desc/argument", doc, XPathConstants.NODESET);
        int kvmPort = 0;
        int mediaPort = 0;
        for (int i = 0; i < arguments.getLength(); i++) {
            String arg = arguments.item(i).getTextContent();
            if (arg.startsWith("kmport=")) kvmPort = displayPort(arg.substring(7));
            if (arg.startsWith("vport=")) mediaPort = displayPort(arg.substring(6));
            if (i + 1 < arguments.getLength() && arg.equals("-kvmport"))
                kvmPort = displayPort(arguments.item(i + 1).getTextContent());
        }
        boolean legacy = console && (identity + " " + vendor).toLowerCase(Locale.ROOT)
                .matches("(?s).*(tw\\.com\\.aten|\\baten\\b|ikvm|supermicro|jviewer|american megatrends|com\\.ami\\.|quanta).*");
        Launch launch = new Launch(path, bytes, origin, title, false, console, kvmPort, mediaPort, false, legacy);
        if (nativeLibraries && !compatibleNative) {
            launch.warning = "This viewer has no native library for " + (windows ? "Windows" : "macOS")
                    + " x64. The console may still open, but virtual media or keyboard features may not work.";
        }
        launch.vendor = vendorName((identity + " " + vendor).toLowerCase(Locale.ROOT), vendor.trim());
        return launch;
    }

    static String vendorName(String text, String declared) {
        if (text.matches("(?s).*(supermicro|tw\\.com\\.aten|\\baten\\b).*")) return "Supermicro · ATEN";
        if (text.contains("quanta")) return "Quanta · AMI";
        if (text.matches("(?s).*(jviewer|american megatrends|com\\.ami\\.|megarac).*")) return "AMI MegaRAC";
        if (text.matches("(?s).*(idrac|avocent|dell).*")) return "Dell iDRAC";
        if (text.matches("(?s).*(\\bilo\\b|hewlett|hpe).*")) return "HPE iLO";
        if (text.matches("(?s).*(lenovo|\\bimm\\b|ibm).*")) return "Lenovo";
        String clean = declared.replaceAll("[\\p{Cntrl}]", " ").trim();
        return clean.isEmpty() || clean.length() > 32 ? "Java console" : clean;
    }

    private static int displayPort(String value) {
        try { return port(value); }
        catch (IOException ignored) { return 0; }
    }

    private static boolean compatibleResources(Element resources, boolean windows) {
        String os = resources.getAttribute("os");
        String arch = resources.getAttribute("arch");
        boolean compatibleOS = os.isEmpty() || os.startsWith(windows ? "Windows" : "Mac");
        boolean compatibleArch = arch.isEmpty() || Arrays.stream(arch.split("\\s+")).anyMatch(
                name -> name.equalsIgnoreCase("amd64") || name.equalsIgnoreCase("x86_64"));
        return compatibleOS && compatibleArch;
    }

    /** Pin only the temporary descriptor to the installed Intel Java 8 product. */
    static void writePinned(Launch launch, Path target, String version) throws Exception {
        require(version.matches("1\\.8\\.0_[0-9]+"), "Oracle Java 8 x64 is required.");
        Document doc = parse(launch.contents);
        XPath xpath = XPathFactory.newInstance().newXPath();
        Element resources = (Element) xpath.evaluate("/jnlp/resources[jar][1]", doc, XPathConstants.NODE);
        if (launch.insyde || !resources.hasAttribute("arch")) resources.setAttribute("arch", "amd64 x86_64");
        NodeList runtimes = (NodeList) xpath.evaluate("//j2se | //java", doc, XPathConstants.NODESET);
        if (runtimes.getLength() == 0) {
            resources.insertBefore(doc.createElement("j2se"), resources.getFirstChild());
            runtimes = doc.getElementsByTagName("j2se");
        }
        for (int i = 0; i < runtimes.getLength(); i++) {
            Element runtime = (Element) runtimes.item(i);
            runtime.setAttribute("version", version);
            runtime.setAttribute("href", "http://java.sun.com/products/autodl/j2se");
        }
        if (!launch.insyde) {
            // Use the selected local snapshot and avoid registering vendor shortcuts.
            doc.getDocumentElement().removeAttribute("href");
            // Permanent generation options do not exist on Java 8 and make Web Start relaunch the JVM.
            NodeList vmArgs = (NodeList) xpath.evaluate("//*[@java-vm-args]", doc, XPathConstants.NODESET);
            for (int i = 0; i < vmArgs.getLength(); i++) ((Element) vmArgs.item(i)).removeAttribute("java-vm-args");
            // Supermicro's 128 MB heap also makes Web Start relaunch, detached from the process we wait for.
            // The Java 8 default heap is larger.
            for (int i = 0; i < runtimes.getLength(); i++) {
                ((Element) runtimes.item(i)).removeAttribute("initial-heap-size");
                ((Element) runtimes.item(i)).removeAttribute("max-heap-size");
            }
            NodeList optional = (NodeList) xpath.evaluate("//information/icon | //information/shortcut | //information/association | //information/related-content | //information/homepage | /jnlp/update", doc, XPathConstants.NODESET);
            for (int i = 0; i < optional.getLength(); i++) {
                Node node = optional.item(i);
                node.getParentNode().removeChild(node);
            }
        }
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        factory.newTransformer().transform(new DOMSource(doc), new StreamResult(target.toFile()));
    }

    static String policy(boolean media) throws IOException {
        String disabled = Security.getProperty("jdk.tls.disabledAlgorithms");
        require(disabled != null && disabled.contains("TLS_RSA_*"),
                "Java has an incompatible TLS policy. Run the KVMFuse installer again.");
        List<String> other = new ArrayList<>();
        for (String cipher : Arrays.asList("256_GCM_SHA384", "128_GCM_SHA256", "256_CBC_SHA256", "128_CBC_SHA256")) {
            other.add(RSA + cipher);
        }
        if (!media) other.add(RSA + "128_CBC_SHA");
        return "jdk.tls.disabledAlgorithms=" + disabled.replace("TLS_RSA_*", String.join(", ", other)) + "\n";
    }

    /**
     * Supermicro (ATEN) and Quanta (AMI MegaRAC) BMCs commonly offer only TLS 1.0/1.1 or RSA key exchange,
     * both for the viewer download and the KVM channel. Re-enable only those, for the viewer process tree.
     */
    static String legacyPolicy() throws IOException {
        String disabled = Security.getProperty("jdk.tls.disabledAlgorithms");
        require(disabled != null, "Java has no TLS policy. Run the KVMFuse installer again.");
        Set<String> allowed = new HashSet<>(Arrays.asList("TLSv1", "TLSv1.1", "TLS_RSA_*"));
        String list = Arrays.stream(disabled.split(",")).map(String::trim)
                .filter(entry -> !entry.isEmpty() && !allowed.contains(entry)).collect(Collectors.joining(", "));
        return "jdk.tls.disabledAlgorithms=" + list + "\n";
    }

    static void cipherCheck(boolean media) throws Exception {
        Set<String> expected = new HashSet<>(Collections.singleton(RSA + "256_CBC_SHA"));
        if (media) expected.add(RSA + "128_CBC_SHA");
        try (SSLSocket socket = (SSLSocket) SSLContext.getDefault().getSocketFactory().createSocket()) {
            Set<String> enabled = Arrays.stream(socket.getEnabledCipherSuites())
                    .filter(name -> name.startsWith("TLS_RSA_")).collect(Collectors.toSet());
            require(enabled.equals(expected), "Unexpected enabled Java RSA cipher set.");
            for (String cipher : expected) socket.setEnabledCipherSuites(new String[]{cipher});
        }
        System.out.println("Java cipher check passed.");
    }

    static Path appJar() throws Exception {
        return Paths.get(Kvm.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    static void checkJava(Path security, boolean media, Consumer<String> log) throws Exception {
        String option = "-Djava.security.properties=" + security.toUri().toASCIIString();
        ProcessBuilder process = new ProcessBuilder(JAVA_BIN.resolve("java.exe").toString(), option,
                "-cp", appJar().toString(), Kvm.class.getName(), "--cipher-check", media ? "1" : "2");
        configureJava(process);
        run(process, null, log);
    }

    static void configureJava(ProcessBuilder process) {
        Map<String, String> env = process.environment();
        env.put("JAVA_HOME", JAVA_HOME.toString());
        env.put("JAVAWS_HOME", JAVA_HOME.toString());
        env.remove("_JAVA_OPTIONS");
        env.remove("JDK_JAVA_OPTIONS");
        env.remove("JAVA_TOOL_OPTIONS");
        env.remove("JAVAWS_VM_ARGS");
    }

    static Path macCommand(String name) throws IOException {
        Path command = HOME.resolve(".local/bin").resolve(name);
        require(Files.isExecutable(command), "Run the KVMFuse macOS installer first.");
        return command;
    }

    /** Supermicro viewers can run without Web Start. KVMFUSE_WEBSTART=1 turns that off. */
    static boolean direct(Launch file) {
        return !file.insyde && file.vendor.startsWith("Supermicro") && !"1".equals(System.getenv("KVMFUSE_WEBSTART"));
    }

    static void launch(Launch file, boolean checkOnly, Consumer<String> log) throws Exception {
        launch(file, checkOnly, direct(file), log, () -> { });
    }

    /** Runs the viewer until it closes. Returns its exit code; "opened" runs once the viewer has been started. */
    static int launch(Launch file, boolean checkOnly, boolean direct, Consumer<String> log, Runnable opened) throws Exception {
        require(WINDOWS || MAC, "This launcher supports Windows x64 and macOS.");
        Path work = Files.createTempDirectory("insyde-ikvm-");
        Path jnlp = work.resolve("launch.jnlp");
        try {
            if (MAC && file.insyde) {
                Files.write(jnlp, file.contents, CREATE_NEW);
                List<String> args = new ArrayList<>();
                args.add(macCommand("kvm").toString());
                args.add("--insyde");
                if (checkOnly) args.add("check");
                args.add(jnlp.toString());
                return run(new ProcessBuilder(args), checkOnly ? null : "yes\n", log, true, opened);
            }
            String arch = System.getProperty("os.arch");
            require("amd64".equals(arch) || "x86_64".equals(arch), "Oracle Java 8 x64 is required.");
            if (direct) return launchDirect(file, work, checkOnly, log, opened);
            return launchWebStart(file, work, checkOnly, log, opened);
        } finally {
            deleteTree(work);
        }
    }

    private static int launchWebStart(Launch file, Path work, boolean checkOnly, Consumer<String> log, Runnable opened)
            throws Exception {
        Path jnlp = work.resolve("launch.jnlp");
        Path security = work.resolve("viewer.security");
        String version = System.getProperty("java.version");
        writePinned(file, jnlp, version);
        log.accept("Requested Oracle Java " + version + " (Intel " + System.getProperty("os.arch") + ").");
        List<String> command = new ArrayList<>(Arrays.asList(JAVA_BIN.resolve(WINDOWS ? "javaws.exe" : "javaws").toString(),
                "-Xnosplash", "-wait"));
        String flag = null;
        if (file.insyde) {
            Files.write(security, policy(file.media).getBytes(US_ASCII), CREATE_NEW);
            checkJava(security, file.media, log);
            flag = "-Djava.security.properties=" + security.toUri().toASCIIString();
            command.add("-J" + flag);
        } else {
            require(Files.isRegularFile(Paths.get(command.get(0))), "Java Web Start is missing. Run setup again.");
            if (!file.warning.isEmpty()) log.accept("Warning: " + file.warning);
            if (file.legacyTls) {
                flag = writeLegacyPolicy(security, log);
                command.add("-J" + flag);
            }
            if (file.site.startsWith("http://")) {
                log.accept("Warning: the BMC serves this viewer over unencrypted HTTP.");
            }
            log.accept("Java Web Start descriptor check passed.");
        }
        if (checkOnly) return 0;
        command.add(jnlp.toString());
        ProcessBuilder process = new ProcessBuilder(command);
        configureJava(process);
        String options = flag;
        if (MAC && file.vendor.startsWith("Supermicro")) options = (flag == null ? "" : flag + " ") + keyboardAgent(work);
        if (options != null) process.environment().put("JAVA_TOOL_OPTIONS", options);
        try {
            return run(process, null, log, true, opened);
        } finally {
            // A relaunched viewer still reads the temporary files after javaws itself has exited.
            while (MAC && viewerRunning(jnlp)) Thread.sleep(1000);
        }
    }

    private static String writeLegacyPolicy(Path security, Consumer<String> log) throws IOException {
        Files.write(security, legacyPolicy().getBytes(US_ASCII), CREATE_NEW);
        log.accept("Legacy BMC compatibility: TLS 1.0/1.1 and RSA key exchange allowed for this viewer.");
        return "-Djava.security.properties=" + security.toUri().toASCIIString();
    }

    /** The Supermicro viewer exits when macOS denies it the keyboard lights; see native/keyboard_fix.c. */
    private static String keyboardAgent(Path work) throws IOException {
        Path keyboard = work.resolve("keyboard-fix.dylib");
        try (InputStream agent = Kvm.class.getResourceAsStream("/keyboard-fix.dylib")) {
            require(agent != null, "The keyboard compatibility fix is missing. Run setup again.");
            Files.copy(agent, keyboard);
        }
        return "-agentpath:" + keyboard;
    }

    /**
     * Downloads the viewer from the BMC and runs it in its own Java process. Web Start would refuse viewers whose
     * signing certificate has expired unless the site is in the exception list.
     */
    private static int launchDirect(Launch file, Path work, boolean checkOnly, Consumer<String> log, Runnable opened)
            throws Exception {
        Path java = JAVA_BIN.resolve(WINDOWS ? "java.exe" : "java");
        require(Files.isRegularFile(java), "Java is missing. Run setup again.");
        Files.write(work.resolve("launch.jnlp"), file.contents, CREATE_NEW);
        if (!file.warning.isEmpty()) log.accept("Warning: " + file.warning);
        if (file.site.startsWith("http://")) log.accept("Warning: the BMC serves this viewer over unencrypted HTTP.");
        log.accept("Direct launch: running the viewer without Java Web Start, so an expired certificate does not block it.");
        String policy = writeLegacyPolicy(work.resolve("viewer.security"), log);
        if (checkOnly) return 0;

        ProcessBuilder fetch = new ProcessBuilder(java.toString(), policy, "-Duser.home=" + HOME, "-cp", appJar().toString(),
                Kvm.class.getName(), "--fetch", work.toString());
        configureJava(fetch);
        run(fetch, null, log);

        List<String> classPath = new ArrayList<>();
        try (Stream<Path> jars = Files.list(work.resolve("jars"))) {
            jars.sorted().forEach(jar -> classPath.add(jar.toString()));
        }
        classPath.add(appJar().toString());
        List<String> command = new ArrayList<>(Arrays.asList(java.toString(), policy, "-Duser.home=" + HOME,
                "-Djava.library.path=" + work.resolve("native")));
        if (MAC) {
            command.add("-Xdock:name=" + file.title);
            command.add(keyboardAgent(work));
        }
        // The launch arguments hold the BMC login, so the viewer process reads them from the file.
        command.addAll(Arrays.asList("-cp", String.join(File.pathSeparator, classPath),
                Kvm.class.getName(), "--viewer", work.toString()));
        ProcessBuilder viewer = new ProcessBuilder(command);
        configureJava(viewer);
        int code = run(viewer, null, log, false, opened);
        if (code != 0) log.accept("Viewer exited with code " + code + ".");
        return code;
    }

    /** Archives of one kind that apply to this system, the main one first. */
    private static List<Element> archives(Document doc, XPath xpath, String kind) throws Exception {
        List<Element> result = new ArrayList<>();
        NodeList nodes = (NodeList) xpath.evaluate("//resources/" + kind, doc, XPathConstants.NODESET);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element archive = (Element) nodes.item(i);
            if (!compatibleResources((Element) archive.getParentNode(), WINDOWS)) continue;
            if ("true".equals(archive.getAttribute("main"))) result.add(0, archive);
            else result.add(archive);
        }
        return result;
    }

    /** "--fetch": download the viewer archives of a launch file into its working folder. */
    static void fetch(Path work) throws Exception {
        Document doc = parse(Files.readAllBytes(work.resolve("launch.jnlp")));
        XPath xpath = XPathFactory.newInstance().newXPath();
        URI base = new URI(xpath.evaluate("/jnlp/@codebase", doc));
        String site = origin(base, true);
        SSLSocketFactory sockets = pinnedFactory(site);
        List<Element> jars = archives(doc, xpath, "jar");
        List<Element> libraries = archives(doc, xpath, "nativelib");
        require(!jars.isEmpty(), "This viewer has no Java application archive for this system.");
        boolean packed = "true".equals(xpath.evaluate("//property[@name='jnlp.packEnabled']/@value", doc));
        boolean versioned = "true".equals(xpath.evaluate("//property[@name='jnlp.versionEnabled']/@value", doc));
        Path jarFolder = Files.createDirectory(work.resolve("jars"));
        Path nativeFolder = Files.createDirectory(work.resolve("native"));
        int number = 0;
        for (Element jar : jars) {
            download(base.resolve(archiveName(jar, versioned)), site, sockets, packed,
                    jarFolder.resolve(String.format("%02d.jar", number++)));
        }
        int found = 0;
        for (Element library : libraries) {
            Path archive = work.resolve(String.format("native-%02d.jar", number++));
            download(base.resolve(archiveName(library, versioned)), site, sockets, packed, archive);
            found += extractLibraries(archive, nativeFolder);
        }
        System.out.println("Downloaded " + jars.size() + " viewer archive(s) and " + found
                + " native library file(s) from " + site + ".");
    }

    /** Web Start's versioned naming: iKVM.jar version 1.2 is served as iKVM__V1.2.jar. */
    static String archiveName(Element archive, boolean versioned) throws IOException {
        String href = archive.getAttribute("href");
        String version = archive.getAttribute("version");
        if (!versioned || version.isEmpty() || !href.endsWith(".jar")) return href;
        require(version.matches("[A-Za-z0-9._-]+"), "Invalid Java resource address.");
        return href.substring(0, href.length() - 4) + "__V" + version + ".jar";
    }

    /** Many BMCs keep only the compressed .jar.pack.gz form that Web Start asks for when packEnabled is set. */
    private static void download(URI address, String site, SSLSocketFactory sockets, boolean packed, Path target)
            throws Exception {
        require(origin(address, true).equals(site) && address.getFragment() == null,
                "Java resources must be served by the displayed management address.");
        URI compressed = new URI(address + ".pack.gz");
        Path raw = target.resolveSibling(target.getFileName() + ".download");
        boolean unpack = packed && address.getQuery() == null;
        int code = get(unpack ? compressed : address, sockets, raw);
        if (code != 200 && address.getQuery() == null) {
            unpack = !unpack;
            code = get(unpack ? compressed : address, sockets, raw);
        }
        require(code == 200, "The BMC answered HTTP " + code + " for " + address.getPath() + ".");
        try {
            if (unpack) {
                try (InputStream stream = new GZIPInputStream(Files.newInputStream(raw));
                        JarOutputStream jar = new JarOutputStream(Files.newOutputStream(target, CREATE_NEW, WRITE))) {
                    Pack200.newUnpacker().unpack(limited(stream), jar);
                }
            } else {
                Files.move(raw, target);
            }
            try (JarFile jar = new JarFile(target.toFile())) {
                require(jar.entries().hasMoreElements(), "The BMC sent an empty viewer archive.");
            }
        } catch (IOException | RuntimeException error) {
            throw new IOException("The BMC sent an invalid viewer archive for " + address.getPath() + ".", error);
        } finally {
            Files.deleteIfExists(raw);
        }
    }

    private static int get(URI address, SSLSocketFactory sockets, Path target) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) address.toURL().openConnection();
        try {
            if (connection instanceof HttpsURLConnection) {
                ((HttpsURLConnection) connection).setSSLSocketFactory(sockets);
                // BMC certificates rarely name their address; the remembered certificate identifies the server.
                ((HttpsURLConnection) connection).setHostnameVerifier((host, session) -> true);
            }
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            int code = connection.getResponseCode();
            if (code != 200) return code;
            try (InputStream input = limited(connection.getInputStream());
                    OutputStream output = Files.newOutputStream(target, CREATE, TRUNCATE_EXISTING, WRITE)) {
                copy(input, output);
            }
            return code;
        } catch (SSLException error) {
            // Show our own certificate message instead of the wrapped one.
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause.getClass() == CertificateException.class) throw new IOException(cause.getMessage(), error);
            }
            throw error;
        } finally {
            connection.disconnect();
        }
    }

    private static InputStream limited(InputStream stream) {
        return new FilterInputStream(stream) {
            private long left = 64L * 1024 * 1024;
            private int count(int read) throws IOException {
                if (read > 0) require((left -= read) >= 0, "A viewer archive is unexpectedly large.");
                return read;
            }
            @Override public int read() throws IOException {
                int value = super.read();
                if (value >= 0) count(1);
                return value;
            }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                return count(super.read(buffer, offset, length));
            }
            @Override public boolean markSupported() { return false; }
        };
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[65536];
        for (int read; (read = input.read(buffer)) > 0; ) output.write(buffer, 0, read);
    }

    static int extractLibraries(Path archive, Path folder) throws IOException {
        int count = 0;
        try (JarFile jar = new JarFile(archive.toFile())) {
            for (JarEntry entry : Collections.list(jar.entries())) {
                String path = entry.getName().replace('\\', '/');
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (entry.isDirectory() || path.startsWith("META-INF/")
                        || !name.matches("[A-Za-z0-9._+-]+\\.(jnilib|dylib|dll|so)")) continue;
                try (InputStream input = limited(jar.getInputStream(entry));
                        OutputStream output = Files.newOutputStream(folder.resolve(name), CREATE_NEW, WRITE)) {
                    copy(input, output);
                }
                count++;
            }
        }
        return count;
    }

    static Path certificateStore() {
        String override = System.getProperty("kvmfuse.certificates");
        if (override != null) return Paths.get(override);
        if (WINDOWS) return Paths.get(System.getenv("APPDATA"), "KVMFuse", "bmc-certificates.txt");
        return HOME.resolve("Library/Application Support/KVMFuse/bmc-certificates.txt");
    }

    /** BMC certificates are self-signed: remember the first one from each address and refuse a different one later. */
    static void checkPin(String site, String fingerprint) throws IOException {
        Path store = certificateStore();
        Files.createDirectories(store.getParent());
        try (FileChannel channel = FileChannel.open(store, CREATE, READ, WRITE, NOFOLLOW_LINKS);
                FileLock lock = channel.lock()) {
            require(channel.size() < 1024 * 1024, "The BMC certificate list is unexpectedly large: " + store);
            ByteBuffer bytes = ByteBuffer.allocate((int) channel.size());
            while (bytes.hasRemaining() && channel.read(bytes) > 0) { }
            String current = new String(bytes.array(), UTF_8);
            for (String line : current.split("\\r?\\n")) {
                String[] entry = line.trim().split("\\s+");
                if (entry.length != 2 || !entry[0].equalsIgnoreCase(site)) continue;
                require(entry[1].equalsIgnoreCase(fingerprint), "The HTTPS certificate of " + site
                        + " changed since KVMFuse first connected. If the BMC really got a new certificate, remove its line from "
                        + store + " and try again.");
                return;
            }
            String prefix = current.isEmpty() || current.endsWith("\n") ? "" : "\n";
            ByteBuffer data = UTF_8.encode(prefix + site + " " + fingerprint + "\n");
            channel.position(channel.size());
            while (data.hasRemaining()) channel.write(data);
            channel.force(true);
        }
        System.out.println("First connection to " + site + ": remembered its certificate (SHA-256 "
                + fingerprint.substring(0, Math.min(16, fingerprint.length())) + "...).");
    }

    private static SSLSocketFactory pinnedFactory(String site) throws Exception {
        TrustManager trust = new X509ExtendedTrustManager() {
            private void verify(X509Certificate[] chain) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("The BMC sent no certificate.");
                try {
                    StringBuilder text = new StringBuilder();
                    for (byte value : MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded())) {
                        text.append(String.format("%02x", value));
                    }
                    checkPin(site, text.toString());
                } catch (CertificateException error) {
                    throw error;
                } catch (Exception error) {
                    throw new CertificateException(error.getMessage(), error);
                }
            }
            private void refuse() throws CertificateException {
                throw new CertificateException("Client certificates are not accepted.");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException { verify(chain); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException { verify(chain); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException { verify(chain); }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { refuse(); }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException { refuse(); }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException { refuse(); }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{trust}, null);
        return context.getSocketFactory();
    }

    /** "--viewer": run the downloaded viewer inside this process, with the arguments from its launch file. */
    static void startViewer(Path work) throws Exception {
        Document doc = parse(Files.readAllBytes(work.resolve("launch.jnlp")));
        XPath xpath = XPathFactory.newInstance().newXPath();
        String main = xpath.evaluate("/jnlp/application-desc/@main-class", doc).trim();
        if (main.isEmpty()) {
            try (JarFile jar = new JarFile(work.resolve("jars/00.jar").toFile())) {
                Manifest manifest = jar.getManifest();
                String declared = manifest == null ? null : manifest.getMainAttributes().getValue("Main-Class");
                main = declared == null ? "" : declared.trim();
            }
        }
        require(!main.isEmpty(), "The viewer does not name its main class.");
        NodeList nodes = (NodeList) xpath.evaluate("/jnlp/application-desc/argument", doc, XPathConstants.NODESET);
        String[] arguments = new String[nodes.getLength()];
        for (int i = 0; i < arguments.length; i++) arguments[i] = nodes.item(i).getTextContent();
        try {
            Class.forName(main, true, ClassLoader.getSystemClassLoader())
                    .getMethod("main", String[].class).invoke(null, (Object) arguments);
        } catch (InvocationTargetException error) {
            throw new IOException("The viewer failed to start: " + error.getCause(), error.getCause());
        }
    }

    /** One plain sentence for a failed launch. */
    static String explain(String message) {
        if (message == null || message.trim().isEmpty()) return "The console could not be opened. The log may show why.";
        String text = message.toLowerCase(Locale.ROOT);
        if (text.matches("(?s).*(timed out|connection refused|no route to host|network is unreachable|unknown host|unknownhost).*"))
            return "Can't reach the BMC. Check the VPN or network, then try again.";
        if (text.contains("the bmc answered http"))
            return "The BMC didn't send its viewer files. Download a new launch file and try again.";
        if (text.matches("(?s).*(handshake|protocol_version|no appropriate protocol|connection reset).*"))
            return "The secure connection to the BMC failed. The log shows the details.";
        return message;
    }

    private static void deleteTree(Path folder) {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                try { Files.deleteIfExists(path); }
                catch (IOException error) { path.toFile().deleteOnExit(); }
            }
        } catch (IOException | UncheckedIOException error) {
            folder.toFile().deleteOnExit();
        }
    }

    /** True while any process has this launch file on its command line. */
    static boolean viewerRunning(Path jnlp) throws IOException {
        Process list = new ProcessBuilder("/bin/ps", "-axww", "-o", "command=").redirectErrorStream(true).start();
        list.getOutputStream().close();
        boolean found = false;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(list.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) found |= line.contains(jnlp.toString());
        }
        return found;
    }

    static void run(ProcessBuilder builder, String input, Consumer<String> log) throws Exception {
        run(builder, input, log, true, () -> { });
    }

    private static int run(ProcessBuilder builder, String input, Consumer<String> log, boolean mustSucceed, Runnable started)
            throws Exception {
        builder.redirectErrorStream(true);
        Process process = builder.start();
        started.run();
        try (OutputStream stream = process.getOutputStream()) {
            if (input != null) stream.write(input.getBytes(UTF_8));
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.matches("(?i).*(session|token|password|authorization|cookie).*")) log.accept(line);
            }
        }
        int code = process.waitFor();
        require(code == 0 || !mustSucceed, "Viewer command failed. Review the Java message or run kvm check.");
        return code;
    }

    static boolean sameSite(String entry, String site) {
        String clean = entry.trim().replaceFirst("/$", "");
        String defaultPort = site.startsWith("http://") ? ":80" : ":443";
        return clean.equalsIgnoreCase(site) || (site.endsWith(defaultPort)
                && clean.equalsIgnoreCase(site.substring(0, site.length() - defaultPort.length())));
    }

    /** Whether a site is in the Java exception list; UNKNOWN when Java keeps that list somewhere else. */
    enum Listed { YES, NO, UNKNOWN }

    static Listed exceptionState(String site) {
        return exceptionState(HOME.resolve(MAC ? "Library/Application Support/Oracle/Java/Deployment"
                : "AppData/LocalLow/Sun/Java/Deployment"), site);
    }

    static Listed exceptionState(Path deployment, String site) {
        try {
            Path props = deployment.resolve("deployment.properties");
            if (Files.exists(props)) {
                Properties settings = new Properties();
                try (InputStream stream = Files.newInputStream(props)) { settings.load(stream); }
                if (settings.containsKey("deployment.user.security.exception.sites")
                        || Boolean.parseBoolean(settings.getProperty("deployment.user.profile.roaming"))
                        || Boolean.parseBoolean(settings.getProperty("deployment.roaming.profile"))) return Listed.UNKNOWN;
            }
            Path list = deployment.resolve("security/exception.sites");
            if (!Files.exists(list, NOFOLLOW_LINKS)) return Listed.NO;
            if (!Files.isRegularFile(list, NOFOLLOW_LINKS) || Files.size(list) >= 4 * 1024 * 1024) return Listed.UNKNOWN;
            String entries = new String(Files.readAllBytes(list), UTF_8);
            return Arrays.stream(entries.split("\\r?\\n")).anyMatch(line -> sameSite(line, site)) ? Listed.YES : Listed.NO;
        } catch (IOException | RuntimeException error) {
            return Listed.UNKNOWN;
        }
    }

    static void addException(String site, Consumer<String> log) throws Exception {
        if (MAC) {
            run(new ProcessBuilder(macCommand("kvm").toString(), "add", site), "yes\n", log);
            return;
        }
        Path deployment = HOME.resolve("AppData/LocalLow/Sun/Java/Deployment");
        Path props = deployment.resolve("deployment.properties");
        if (Files.exists(props)) {
            Properties settings = new Properties();
            try (InputStream stream = Files.newInputStream(props)) { settings.load(stream); }
            require(!settings.containsKey("deployment.user.security.exception.sites")
                    && !Boolean.parseBoolean(settings.getProperty("deployment.user.profile.roaming"))
                    && !Boolean.parseBoolean(settings.getProperty("deployment.roaming.profile")),
                    "Custom Java security settings detected. Use Java Settings to manage the exception list.");
        }
        Path list = deployment.resolve("security/exception.sites");
        require(!Files.exists(list, NOFOLLOW_LINKS) || Files.isRegularFile(list, NOFOLLOW_LINKS),
                "Unexpected exception list. Use Java Settings.");
        Files.createDirectories(list.getParent());
        try (FileChannel channel = FileChannel.open(list, CREATE, READ, WRITE, NOFOLLOW_LINKS);
                FileLock lock = channel.lock()) {
            require(channel.size() < 4 * 1024 * 1024, "Please manage this large exception list using Java Settings.");
            ByteBuffer bytes = ByteBuffer.allocate((int) channel.size());
            while (bytes.hasRemaining() && channel.read(bytes) > 0) {}
            String current = new String(bytes.array(), UTF_8);
            if (Arrays.stream(current.split("\\r?\\n")).anyMatch(line -> sameSite(line, site))) {
                log.accept("Site already listed.");
                return;
            }
            String prefix = !current.isEmpty() && !current.endsWith("\n") ? "\r\n" : "";
            ByteBuffer data = UTF_8.encode(prefix + site + "\r\n");
            channel.position(channel.size());
            while (data.hasRemaining()) channel.write(data);
            channel.force(true);
        }
        log.accept("Java exception added for " + site);
    }

    static void settings() throws IOException {
        Path command = MAC ? macCommand("jsec") : JAVA_BIN.resolve("javacpl.exe");
        new ProcessBuilder(command.toString()).start();
    }

    static boolean confirm(String message) throws IOException {
        System.out.print(message + " [y/N] ");
        String answer = new BufferedReader(new InputStreamReader(System.in)).readLine();
        return "y".equalsIgnoreCase(answer) || "yes".equalsIgnoreCase(answer);
    }

    static void cli(String[] args) throws Exception {
        String command = args.length == 0 ? "" : args[0];
        if ("help".equals(command) || "--help".equals(command)) {
            System.out.println("kvm [FILE]        Open the latest or specified console JNLP\n"
                    + "kvm check [FILE]  Validate a JNLP and Java compatibility\n"
                    + "kvm add [HOST]    Confirm a trusted Java exception\n"
                    + "jsec              Open Java Settings");
            return;
        }
        if ("security".equals(command)) { settings(); return; }
        if ("add".equals(command)) {
            require(args.length <= 2, "Expected kvm add [HOST].");
            String origin = args.length == 1 ? latest().site
                    : site(new URI(args[1].contains("://") ? args[1] : "https://" + args[1]));
            if (MAC) {
                Process process = new ProcessBuilder(macCommand("kvm").toString(), "add", origin).inheritIO().start();
                require(process.waitFor() == 0, "Could not update the Java exception list.");
            } else if (confirm("Allow Java applications from " + origin + " through the exception list?")) {
                addException(origin, System.out::println);
            }
            return;
        }
        boolean check = "check".equals(command) || "--check".equals(command);
        int first = check ? 1 : 0;
        require(args.length - first <= 1, "Choose one JNLP file.");
        Launch file = args.length == first ? latest() : validate(Paths.get(args[first]), WINDOWS);
        System.out.println("Selected file: " + file.file.getFileName() + " (" + file.title + ")");
        if (check || confirm("Run viewer code from " + file.site + "?")) launch(file, check, System.out::println);
    }

    public static void main(String[] args) {
        try {
            if (args.length > 0 && "--cipher-check".equals(args[0])) {
                require(args.length == 2, "Invalid cipher check mode.");
                cipherCheck("1".equals(args[1]));
            } else if (args.length == 2 && "--fetch".equals(args[0])) {
                fetch(Paths.get(args[1]));
            } else if (args.length == 2 && "--viewer".equals(args[0])) {
                startViewer(Paths.get(args[1]));
            } else if (args.length > 0 && "--cli".equals(args[0])) {
                cli(Arrays.copyOfRange(args, 1, args.length));
            } else {
                // Cmd+Q goes through the window, which warns while consoles are open.
                System.setProperty("apple.eawt.quitStrategy", "CLOSE_ALL_WINDOWS");
                System.setProperty("awt.useSystemAAFontSettings", "on");
                System.setProperty("swing.aatext", "true");
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                SwingUtilities.invokeLater(() -> new KvmWindow().setVisible(true));
            }
        } catch (Exception error) {
            System.err.println("KVMFuse: " + error.getMessage());
            System.exit(1);
        }
    }
}
