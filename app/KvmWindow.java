import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;

/** Shared look: sizes are in points and scale with the Windows display DPI. */
final class Ui {
    private Ui() { }

    /** Java 8 is not DPI-aware on Windows; the launcher sets sun.java2d.dpiaware and the UI scales itself. */
    static final float SCALE = Kvm.WINDOWS
            ? Math.max(1f, Toolkit.getDefaultToolkit().getScreenResolution() / 96f) : 1f;

    /** Follows the macOS appearance. Java 8 always gets a light title bar on Windows, so the window matches that. */
    private static volatile boolean dark = systemDark();

    // The macOS system grays: window, separator, page and label colors.
    static final Color BACKGROUND = tone(0xFFFFFF, 0x1E1E1E);
    static final Color EDGE = tone(0xE6E6E6, 0x343434);
    static final Color WELL = tone(0xF6F6F6, 0x282828);
    static final Color TEXT = tone(0x262626, 0xDDDDDD);
    static final Color MUTED = tone(0x737373, 0x9A9A9A);
    static final Color DIM = tone(0xB0B0B0, 0x626262);
    static final Color GOOD = tone(0x1E7B45, 0x6CCB8E);
    /** The accent color chosen in the system settings. */
    private static volatile int accent = systemAccent();
    static final Color ACCENT = new Color(0) {
        private static final long serialVersionUID = 1L;
        @Override public int getRGB() { return 0xFF000000 | accent; }
    };
    /** The accent for text: deeper on a light window and paler on a dark one, so small text stays readable. */
    static final Color NOTE = new Color(0) {
        private static final long serialVersionUID = 1L;
        @Override public int getRGB() {
            int target = dark ? 0xDD : 0, share = dark ? 40 : 10, mixed = 0xFF;
            for (int shift = 16; shift >= 0; shift -= 8) {
                mixed = mixed << 8 | ((accent >> shift & 255) * (100 - share) + target * share) / 100;
            }
            return mixed;
        }
    };

    /** A color with a light and a dark value, read each time it is painted. */
    private static Color tone(int light, int night) {
        return new Color(light) {
            private static final long serialVersionUID = 1L;
            @Override public int getRGB() { return 0xFF000000 | (dark ? night : light); }
        };
    }

    /** Re-reads the system appearance. Runs a short command, so call it off the event thread. */
    static boolean appearanceChanged() {
        boolean now = systemDark();
        boolean changed = now != dark;
        dark = now;
        int color = systemAccent();
        changed |= color != accent;
        accent = color;
        return changed;
    }

    private static boolean systemDark() {
        String forced = System.getProperty("kvmfuse.theme");
        if (forced != null) return "dark".equals(forced);
        return Kvm.MAC && "Dark".equals(setting("AppleInterfaceStyle"));
    }

    private static int systemAccent() {
        if (!Kvm.MAC) {
            Object color = Toolkit.getDefaultToolkit().getDesktopProperty("win.item.hotlightColor");
            return color instanceof Color ? ((Color) color).getRGB() & 0xFFFFFF : 0x0067C0;
        }
        String forced = System.getProperty("kvmfuse.accent");
        String choice = forced != null ? forced : setting("AppleAccentColor");
        switch (choice == null ? "" : choice) {
            case "-1": return dark ? 0x8C8C8C : 0x7A7A7A;
            case "0": return dark ? 0xD13B40 : 0xCC3338;
            case "1": return dark ? 0xC96512 : 0xC96300;
            case "2": return dark ? 0xD0A200 : 0xC79A00;
            case "3": return dark ? 0x4A9135 : 0x43892D;
            case "5": return dark ? 0x8E458F : 0x8A398B;
            case "6": return dark ? 0xCB3F80 : 0xCC397D;
            // The blue macOS uses for selected items; the plain accent is glaring on a large button.
            default: return dark ? 0x0059D1 : 0x0064E1;
        }
    }

    /** A macOS global setting, or null when it is not set. */
    private static String setting(String name) {
        try {
            Process read = new ProcessBuilder("/usr/bin/defaults", "read", "-g", name)
                    .redirectError(ProcessBuilder.Redirect.to(new java.io.File("/dev/null"))).start();
            read.getOutputStream().close();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(read.getInputStream()))) {
                return reader.readLine();
            }
        } catch (java.io.IOException error) {
            return null;
        }
    }

    static final String SANS = pick(Kvm.WINDOWS ? new String[]{"Segoe UI Variable Text", "Segoe UI"}
            : new String[]{"Helvetica Neue", ".AppleSystemUIFont"}, Font.SANS_SERIF);
    static final String MONO = pick(Kvm.WINDOWS ? new String[]{"Cascadia Mono", "Consolas"}
            : new String[]{"SF Mono", "Menlo"}, Font.MONOSPACED);

    private static String pick(String[] names, String fallback) {
        java.util.Set<String> installed = new java.util.HashSet<>(java.util.Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String name : names) if (installed.contains(name)) return name;
        return fallback;
    }

    /** Focus rings appear only while the keyboard is in use, as in native apps. */
    static volatile boolean keyboard;

    static {
        Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            boolean typing = event.getID() == KeyEvent.KEY_PRESSED;
            if (typing != keyboard && (typing || event.getID() == MouseEvent.MOUSE_PRESSED)) {
                keyboard = typing;
                for (Window window : Window.getWindows()) window.repaint();
            }
        }, AWTEvent.KEY_EVENT_MASK | AWTEvent.MOUSE_EVENT_MASK);
    }

    static int px(double points) { return Math.round((float) points * SCALE); }
    static Font sans(double size, boolean bold) { return new Font(SANS, bold ? Font.BOLD : Font.PLAIN, px(size)); }
    static Font mono(double size, boolean bold) { return new Font(MONO, bold ? Font.BOLD : Font.PLAIN, px(size)); }

    static Graphics2D smooth(Graphics graphics) {
        Graphics2D paint = (Graphics2D) graphics.create();
        paint.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        paint.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        paint.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        paint.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        paint.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return paint;
    }

    static JLabel label(String text, Font font, Color color) {
        JLabel label = new JLabel(text) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D paint = smooth(graphics);
                super.paintComponent(paint);
                paint.dispose();
            }
        };
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    static JPanel clear(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static EmptyBorder pad(double top, double left, double bottom, double right) {
        return new EmptyBorder(px(top), px(left), px(bottom), px(right));
    }

    /** Flat rounded surface with an optional hairline edge. */
    static JPanel surface(LayoutManager layout, Color fill, Color edge, double radius) {
        JPanel panel = new JPanel(layout) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D paint = smooth(graphics);
                float arc = px(radius * 2);
                RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, arc, arc);
                paint.setColor(fill);
                paint.fill(shape);
                if (edge != null) {
                    paint.setColor(edge);
                    paint.draw(shape);
                }
                paint.dispose();
            }
        };
        panel.setOpaque(false);
        return panel;
    }
}

/** The filled main action, a quiet tinted button, or a plain text link. */
final class ActionButton extends JButton {
    private static final long serialVersionUID = 1L;
    enum Kind { MAIN, QUIET, LINK }
    private final Kind kind;
    private final boolean accented;

    ActionButton(String text, Kind kind) { this(text, kind, kind == Kind.MAIN); }

    ActionButton(String text, Kind kind, boolean accented) {
        super(text);
        this.kind = kind;
        this.accented = accented;
        setFont(Ui.sans(kind == Kind.MAIN ? 15 : kind == Kind.QUIET ? 13 : 12, kind != Kind.LINK));
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setRolloverEnabled(true);
        setBorder(kind == Kind.MAIN ? Ui.pad(12, 22, 12, 22) : kind == Kind.QUIET ? Ui.pad(6, 13, 6, 13) : Ui.pad(4, 0, 4, 0));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent event) { repaint(); }
            @Override public void focusLost(FocusEvent event) { repaint(); }
        });
    }

    @Override public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        Insets insets = getInsets();
        int width = (int) Math.ceil(metrics.getStringBounds(getText(), null).getWidth()) + insets.left + insets.right;
        return new Dimension(width, metrics.getAscent() + metrics.getDescent() + insets.top + insets.bottom);
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D paint = Ui.smooth(graphics);
        ButtonModel model = getModel();
        boolean enabled = isEnabled();
        float arc = Ui.px(kind == Kind.MAIN ? 20 : 14);
        RoundRectangle2D shape = new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), arc, arc);
        boolean filled = accented && kind != Kind.LINK;
        Color ink = filled && enabled ? Ui.ACCENT : Ui.TEXT;
        Color text = enabled ? Ui.TEXT : Ui.DIM;
        int alpha;
        if (filled) {
            alpha = !enabled ? 16 : model.isPressed() ? 190 : model.isRollover() ? 222 : 255;
            // Dark text on light accents such as yellow.
            if (enabled) text = ink.getRed() * 299 + ink.getGreen() * 587 + ink.getBlue() * 114 > 165000
                    ? Color.BLACK : Color.WHITE;
        } else if (kind == Kind.QUIET) {
            alpha = !enabled ? 8 : model.isPressed() ? 44 : model.isRollover() ? 32 : 18;
        } else {
            alpha = 0;
            if (enabled && !model.isRollover()) text = accented ? Ui.NOTE : Ui.MUTED;
        }
        paint.setColor(new Color(ink.getRed(), ink.getGreen(), ink.getBlue(), alpha));
        paint.fill(shape);
        boolean focused = isFocusOwner() && enabled && Ui.keyboard;
        if (focused && kind != Kind.LINK) {
            paint.setColor(kind == Kind.MAIN ? Ui.TEXT : Ui.ACCENT);
            paint.setStroke(new BasicStroke(Ui.px(2)));
            float inset = Ui.px(1);
            paint.draw(new RoundRectangle2D.Float(inset, inset, getWidth() - 2 * inset, getHeight() - 2 * inset, arc, arc));
        }
        paint.setFont(getFont());
        paint.setColor(text);
        FontMetrics metrics = paint.getFontMetrics();
        String label = getText();
        float x = kind == Kind.LINK ? getInsets().left
                : (float) (getWidth() - metrics.getStringBounds(label, paint).getWidth()) / 2f;
        float y = (getHeight() - metrics.getAscent() - metrics.getDescent()) / 2f + metrics.getAscent();
        paint.drawString(label, x, y);
        if (focused && kind == Kind.LINK) {
            // A frame would cut through the text; links have no padding.
            paint.fill(new java.awt.geom.Rectangle2D.Float(x, y + Ui.px(3),
                    (float) metrics.getStringBounds(label, paint).getWidth(), Ui.px(1)));
        }
        paint.dispose();
    }
}

final class KvmWindow extends JFrame {
    private static final long serialVersionUID = 1L;

    KvmWindow() {
        super("KVMFuse");
        URL icon = KvmWindow.class.getResource("/icon.png");
        if (icon != null) setIconImage(new ImageIcon(icon).getImage());
        if (Kvm.MAC) {
            // Run the window color under a transparent title bar.
            getRootPane().putClientProperty("apple.awt.fullWindowContent", Boolean.TRUE);
            getRootPane().putClientProperty("apple.awt.transparentTitleBar", Boolean.TRUE);
        }
        KvmPanel panel = new KvmPanel(Kvm.MAC ? 26 : 0);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                int open = panel.running();
                if (open == 0) {
                    panel.stop();
                    dispose();
                    System.exit(0);
                }
                Object[] choices = {"Minimize", "Cancel"};
                if (JOptionPane.showOptionDialog(KvmWindow.this, (open == 1 ? "1 console is" : open + " consoles are")
                        + " still open.\nKVMFuse has to keep running until you close " + (open == 1 ? "it." : "them."),
                        "KVMFuse", JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, choices, choices[0]) == 0) {
                    setExtendedState(ICONIFIED);
                }
            }
        });
        setContentPane(panel);
        getRootPane().setDefaultButton(panel.defaultButton());
        setBackground(Ui.BACKGROUND);
        if (Kvm.MAC) setTitle("");  // The panel shows the name.
        pack();
        setResizable(false);
        setLocationRelativeTo(null);
        panel.start();
    }
}

/** One server's console: its launch file, state and log. */
final class Console {
    enum State { READY, STARTING, OPEN, CLOSED, FAILED }

    final Kvm.Launch file;
    final String host;
    final boolean plain;
    /** Kept from the file's date when it was added; replacing the file adds a new entry. */
    final long modified;
    final StringBuilder log = new StringBuilder();
    State state = State.READY;
    /** What went wrong, or empty. */
    String message = "";
    boolean direct;
    private String reason;
    private long openedAt;

    Console(Kvm.Launch file) {
        this.file = file;
        java.net.URI site = java.net.URI.create(file.site);
        plain = "http".equals(site.getScheme());
        host = site.getHost();
        long time;
        try { time = Files.getLastModifiedTime(file.file).toMillis(); }
        catch (Exception error) { time = System.currentTimeMillis(); }
        modified = time;
        direct = Kvm.direct(file);
        write(file.title + " from " + file.site);
        if (!file.warning.isEmpty()) write("Note: " + file.warning);
        if (file.kvmPort > 0) write("KVM port " + file.kvmPort);
        if (file.mediaPort > 0) write("Media port " + file.mediaPort);
    }

    boolean running() { return state == State.STARTING || state == State.OPEN; }

    void write(String line) {
        if (line.startsWith("KVMFuse: ")) reason = line.substring(9);
        if (log.length() > 0) log.append('\n');
        log.append(line);
        if (log.length() > 16000) log.delete(0, log.indexOf("\n", log.length() - 16000) + 1);
    }

    void begin() {
        state = State.STARTING;
        message = "";
        reason = null;
        openedAt = 0;
        log.setLength(0);
    }

    void opened(long now) {
        state = State.OPEN;
        openedAt = now;
    }

    void ended(int code, Throwable error, long now) {
        if (error != null) {
            String text = error.getMessage() == null ? error.toString() : error.getMessage();
            write("Stopped: " + text);
            state = State.FAILED;
            message = Kvm.explain(reason == null ? text : reason);
        } else if (openedAt > 0 && now - openedAt < 60000) {
            state = code == 0 ? State.CLOSED : State.FAILED;
            message = (code == 0 ? "Closed soon after opening." : "The viewer stopped soon after opening (code " + code + ").")
                    + " If you didn't close it, the launch file may already be used. Download a new one.";
        } else {
            state = State.CLOSED;
            write("Console closed.");
        }
    }

    String age(long now) {
        long minutes = Math.max(0, (now - modified) / 60000);
        return minutes < 1 ? "Just downloaded" : minutes < 10 ? "Ready, " + minutes + " min old" : minutes < 60 ? minutes + " min old"
                : minutes < 48 * 60 ? (minutes / 60) + " h old" : (minutes / 1440) + " days old";
    }

    /** One line for the window: what is going on with this server. */
    String status(long now) {
        long minutes = (now - openedAt) / 60000;
        switch (state) {
            case STARTING: return "Starting…";
            case OPEN: return minutes < 1 ? "Open" : minutes < 60 ? "Open for " + minutes + " min"
                    : "Open for " + minutes / 60 + " h " + minutes % 60 + " min";
            case CLOSED: return "Closed";
            case FAILED: return "Couldn't open";
            default: return age(now) + (now - modified >= 10 * 60000 ? ", may have expired" : "");
        }
    }
}

/** Notices launch files as they are downloaded. */
final class LaunchInbox {
    static final class Arrival {
        final Path file;
        final Kvm.Launch launch;
        final String problem;
        Arrival(Path file, Kvm.Launch launch, String problem) {
            this.file = file;
            this.launch = launch;
            this.problem = problem;
        }
    }

    private static final long RECENT = 10 * 60 * 1000;
    private final Path folder;
    private final java.util.Map<Path, String> seen = new java.util.HashMap<>();
    /** Files that failed once; they may still be downloading, so they get a second look. */
    private final java.util.Map<Path, String> suspect = new java.util.HashMap<>();
    private boolean first = true;

    LaunchInbox(Path folder) { this.folder = folder; }

    /** New or changed launch files, oldest first. The first call offers recent files and always the newest usable one. */
    List<Arrival> poll() throws java.io.IOException {
        List<Path> files;
        try (java.util.stream.Stream<Path> entries = Files.list(folder)) {
            files = entries.filter(Files::isRegularFile).collect(java.util.stream.Collectors.toList());
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
        boolean starting = first;
        first = false;
        seen.keySet().retainAll(new java.util.HashSet<>(files));
        suspect.keySet().retainAll(new java.util.HashSet<>(files));
        files.sort(java.util.Comparator.comparingLong((Path file) -> file.toFile().lastModified()));
        List<Arrival> arrivals = new java.util.ArrayList<>();
        if (starting) {
            Path newest = null;
            try { newest = Kvm.latest(folder, Kvm.WINDOWS).file; }
            catch (Exception none) { }
            for (Path file : files) {
                if (file.equals(newest) || System.currentTimeMillis() - file.toFile().lastModified() <= RECENT) continue;
                seen.put(file, stamp(file));
            }
        }
        for (Path file : files) {
            String stamp = stamp(file);
            if (stamp.equals(seen.get(file))) continue;
            if (!Kvm.looksLikeJnlp(file)) {
                seen.put(file, stamp);
                continue;
            }
            try {
                arrivals.add(new Arrival(file, Kvm.validate(file, Kvm.WINDOWS), null));
                seen.put(file, stamp);
            } catch (Exception error) {
                if (!stamp.equals(suspect.put(file, stamp))) continue;
                seen.put(file, stamp);
                arrivals.add(new Arrival(file, null, error.getMessage()));
            }
        }
        return arrivals;
    }

    private static String stamp(Path file) { return file.toFile().lastModified() + ":" + file.toFile().length(); }
}

final class KvmPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    /** Text width in points. Not called WIDTH, which components inherit with another meaning. */
    private static final int CONTENT = 440 - 40;
    /** Room for the list's scroll bar in the right margin, so rows keep their full width. */
    private static final int GUTTER = 14;
    /** Height at which the list starts to scroll. */
    private static final int TALLEST = 560;

    private final JPanel body = Ui.clear(new BorderLayout());
    private final JTextArea log = new JTextArea();
    private final JComponent well = activity();
    private final List<Console> consoles = new java.util.ArrayList<>();
    /** The selected server. It shows everything; the others show only their address. */
    private Console current;
    /** The server whose log is showing, or null. */
    private Console logged;
    private JButton primary;
    private JScrollPane list;
    private JComponent selectedRow;
    private Console shownSelection;
    /** Problem with a new download or the Downloads folder, shown until something newer happens. */
    private String notice = "";
    private String folderProblem = "";
    private final Timer noticeEnd = new Timer(12000, event -> {
        notice = "";
        refresh();
    });
    private String shown;
    private long arrivedAt;
    /** Addresses already confirmed since KVMFuse started, with the way they are opened. */
    private final java.util.Set<String> confirmed = new java.util.HashSet<>();
    private final Timer clock = new Timer(20000, event -> refresh());
    private volatile boolean watching;

    /** Wrapped message text at the window's fixed width. */
    private static final class Prose extends JComponent {
        private static final long serialVersionUID = 1L;
        private final String text;
        private final Color color;

        Prose(String text, Color color) {
            this.text = text.trim();
            this.color = color;
            setFont(Ui.sans(13, false));
            getAccessibleContext().setAccessibleName(this.text);
        }

        @Override public javax.accessibility.AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {
                private static final long serialVersionUID = 1L;
                @Override public javax.accessibility.AccessibleRole getAccessibleRole() {
                    return javax.accessibility.AccessibleRole.LABEL;
                }
            };
            return accessibleContext;
        }

        /** Breaks at spaces, and inside words longer than a line, such as file paths. */
        private List<String> lines() {
            FontMetrics metrics = getFontMetrics(getFont());
            int width = Ui.px(CONTENT);
            List<String> lines = new java.util.ArrayList<>();
            String line = "";
            for (String word : text.split("\\s+")) {
                String longer = line.isEmpty() ? word : line + " " + word;
                if (metrics.stringWidth(longer) <= width) {
                    line = longer;
                    continue;
                }
                if (!line.isEmpty()) lines.add(line);
                while (word.length() > 1 && metrics.stringWidth(word) > width) {
                    int end = word.length() - 1;
                    while (end > 1 && metrics.stringWidth(word.substring(0, end)) > width) end--;
                    lines.add(word.substring(0, end));
                    word = word.substring(end);
                }
                line = word;
            }
            if (!line.isEmpty()) lines.add(line);
            return lines;
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D paint = Ui.smooth(graphics);
            paint.setFont(getFont());
            paint.setColor(color);
            FontMetrics metrics = getFontMetrics(getFont());
            int y = metrics.getAscent();
            for (String line : lines()) {
                paint.drawString(line, 0, y);
                y += metrics.getHeight() + Ui.px(1);
            }
            paint.dispose();
        }

        @Override public Dimension getPreferredSize() {
            int height = lines().size() * (getFontMetrics(getFont()).getHeight() + Ui.px(1));
            return new Dimension(Ui.px(CONTENT), height);
        }
    }

    /** A small status light. */
    private static final class Dot extends JComponent {
        private static final long serialVersionUID = 1L;
        private final Color color;
        Dot(Color color) { this.color = color; }
        @Override public Dimension getPreferredSize() { return new Dimension(Ui.px(14), Ui.px(8)); }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D paint = Ui.smooth(graphics);
            paint.setColor(color);
            paint.fill(new java.awt.geom.Ellipse2D.Float(0, 0, Ui.px(8), Ui.px(8)));
            paint.dispose();
        }
    }

    KvmPanel(int titleBar) {
        super(new BorderLayout());
        setBackground(Ui.BACKGROUND);
        setBorder(Ui.pad(titleBar == 0 ? 8 : titleBar, 20, 14, 20 - GUTTER));
        add(body, BorderLayout.CENTER);
        refresh();
    }

    private static JPanel stack() {
        JPanel panel = Ui.clear(null);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setAlignmentX(0);  // Centered lines can round up to an extra pixel.
        return panel;
    }

    /** Adds one full-width line with space above it. */
    private static void line(JPanel stack, JComponent content, double above) {
        JPanel line = Ui.clear(new BorderLayout());
        line.setAlignmentX(0);
        line.setBorder(Ui.pad(above, 0, 0, 0));
        line.add(content, BorderLayout.CENTER);
        stack.add(line);
    }

    private static JPanel flow(int align, JComponent... parts) {
        JPanel flow = Ui.clear(new FlowLayout(align, 0, 0));
        for (JComponent part : parts) flow.add(part);
        return flow;
    }

    /** A quiet button for the less common actions. */
    private static JButton minor(String text, String tip, Runnable action) {
        JButton button = new ActionButton(text, ActionButton.Kind.QUIET);
        button.setFont(Ui.sans(13, false));
        button.setBorder(Ui.pad(5, 11, 5, 11));
        button.setToolTipText(tip);
        button.addActionListener(event -> action.run());
        return button;
    }

    private static JPanel buttons(JButton... buttons) {
        JPanel row = flow(FlowLayout.LEFT);
        for (JButton button : buttons) {
            if (row.getComponentCount() > 0) row.add(Box.createHorizontalStrut(Ui.px(6)));
            row.add(button);
        }
        return row;
    }

    private JComponent status(Console console, long now, int align) {
        return flow(align, new Dot(light(console)), Ui.label(console.status(now), Ui.sans(13, false), Ui.MUTED));
    }

    /** Where the Java exception stands, why the console did not open, and everything else you can do with a server. */
    private void details(JPanel stack, Console console) {
        if (!console.direct) {
            Kvm.Listed listed = Kvm.exceptionState(console.file.site);
            JPanel state = flow(FlowLayout.LEFT, Ui.label(listed == Kvm.Listed.YES ? "Java exception added"
                    : listed == Kvm.Listed.NO ? "Java may block this address" : "Can't check Java's exception list",
                    Ui.sans(13, false), Ui.MUTED));
            if (needsException(console)) {
                state.add(Box.createHorizontalStrut(Ui.px(8)));
                state.add(minor("Add exception", "Let Java run applications from this address", () -> addException(console)));
            }
            line(stack, state, 8);
        }
        if (!console.message.isEmpty() && !console.running()) line(stack, new Prose(console.message, Ui.NOTE), 6);
        List<JButton> actions = new java.util.ArrayList<>();
        actions.add(minor(logged == console ? "Hide log" : "Show log", null, () -> showLog(logged == console ? null : console)));
        actions.add(minor("Copy log", null, () -> copyLog(console)));
        if (!console.running()) {
            actions.add(minor("Remove", "Remove from this list. The downloaded file stays.", () -> remove(console)));
            if (Kvm.direct(console.file)) {
                actions.add(console.direct ? minor("Use Web Start", "Open through Java Web Start instead", () -> switchMode(console))
                        : minor("Open directly", "Open without Java Web Start", () -> switchMode(console)));
            }
        }
        line(stack, buttons(actions.toArray(new JButton[0])), 10);
    }

    private static JButton small(String text, boolean accented) {
        JButton button = new ActionButton(text, ActionButton.Kind.QUIET, accented);
        button.setFont(Ui.sans(13, false));
        button.setBorder(Ui.pad(6, 16, 6, 16));
        return button;
    }

    /** Text on the left, controls on the right. */
    private static JPanel split(JComponent text, JComponent... controls) {
        JPanel middle = Ui.clear(new GridBagLayout());
        middle.add(flow(FlowLayout.RIGHT, controls));
        JPanel split = Ui.clear(new BorderLayout(Ui.px(8), 0));
        split.add(text, BorderLayout.CENTER);
        split.add(middle, BorderLayout.EAST);
        return split;
    }

    /** No server yet: say where launch files come from. */
    private JComponent emptyView() {
        JPanel text = stack();
        line(text, Ui.label("No server yet", Ui.sans(17, true), Ui.TEXT), 0);
        line(text, Ui.label("Launch files you download appear here", Ui.sans(13, false), Ui.MUTED), 2);
        text.setBorder(Ui.pad(8, 0, 8, 0));
        return text;
    }

    /** A server that is not selected: its address, with a light for its state. */
    private static final class Tab extends JButton {
        private static final long serialVersionUID = 1L;
        private final Color light;

        Tab(String host, Color light) {
            super(host);
            this.light = light;
            setFont(Ui.sans(15, false));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override public Dimension getPreferredSize() { return new Dimension(Ui.px(CONTENT), Ui.px(38)); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D paint = Ui.smooth(graphics);
            boolean focused = isFocusOwner() && Ui.keyboard;
            if (getModel().isRollover() || focused) {
                paint.setColor(Ui.WELL);
                paint.fill(new RoundRectangle2D.Float(0, Ui.px(2), getWidth(), getHeight() - Ui.px(4), Ui.px(14), Ui.px(14)));
            }
            if (focused) {
                paint.setColor(Ui.ACCENT);
                paint.setStroke(new BasicStroke(Ui.px(2)));
                paint.draw(new RoundRectangle2D.Float(Ui.px(1), Ui.px(3), getWidth() - Ui.px(2), getHeight() - Ui.px(6), Ui.px(14), Ui.px(14)));
            }
            paint.setColor(light);
            paint.fill(new java.awt.geom.Ellipse2D.Float(0, (getHeight() - Ui.px(8)) / 2f, Ui.px(8), Ui.px(8)));
            paint.setFont(getFont());
            paint.setColor(getModel().isRollover() ? Ui.TEXT : Ui.MUTED);
            FontMetrics metrics = paint.getFontMetrics();
            String text = getText();
            int room = getWidth() - Ui.px(24);
            for (int end = text.length(); metrics.stringWidth(text) > room && end > 1; end--) text = getText().substring(0, end - 1) + "…";
            paint.drawString(text, Ui.px(16), (getHeight() - metrics.getAscent() - metrics.getDescent()) / 2 + metrics.getAscent());
            paint.dispose();
        }
    }

    private static Color light(Console console) {
        return console.state == Console.State.OPEN ? Ui.GOOD : console.state == Console.State.CLOSED ? Ui.DIM : Ui.NOTE;
    }

    /** All servers. Only the selected one is unfolded. */
    private JComponent listView(long now) {
        JPanel rows = stack();
        for (Console console : consoles) {
            JPanel row = stack();
            boolean first = rows.getComponentCount() == 0;
            javax.swing.border.Border rule = BorderFactory.createMatteBorder(first ? 0 : 1, 0, 0, 0, Ui.EDGE);
            if (console == current) {
                row.setBorder(BorderFactory.createCompoundBorder(rule, Ui.pad(12, 0, 14, 0)));
                unfolded(row, console, now);
                selectedRow = row;
            } else {
                row.setBorder(BorderFactory.createCompoundBorder(rule, Ui.pad(3, 0, 3, 0)));
                Tab tab = new Tab(console.host, light(console));
                tab.setToolTipText(console.file.vendor + ", " + console.file.site + ", " + console.status(now));
                tab.getAccessibleContext().setAccessibleName(console.host + ", " + console.status(now));
                tab.addActionListener(event -> focusOn(console));
                line(row, tab, 0);
            }
            rows.add(row);
        }
        if (rows.getPreferredSize().height <= Ui.px(TALLEST)) return rows;
        list = scroller(rows);
        list.setPreferredSize(new Dimension(1, Ui.px(TALLEST)));
        list.setViewportBorder(Ui.pad(0, 0, 0, GUTTER - 8));
        return list;
    }

    private void unfolded(JPanel row, Console console, long now) {
        JPanel text = stack();
        line(text, address(console), 0);
        line(text, status(console, now, FlowLayout.LEFT), 4);
        JPanel main = text;
        if (console.state != Console.State.OPEN) {
            JButton open = small(openLabel(console), true);
            open.addActionListener(event -> openConsole(console));
            open.setEnabled(!console.running());
            primary = open;
            main = split(text, open);
        }
        line(row, main, 0);
        details(row, console);
        if (logged == console) line(row, well, 4);
    }

    JButton defaultButton() { return primary; }
    int running() { return (int) consoles.stream().filter(Console::running).count(); }

    /** Watches Downloads and the system appearance until stop(). */
    void start() {
        if (watching) return;
        watching = true;
        clock.start();
        Thread thread = new Thread(this::watch, "downloads");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        watching = false;
        clock.stop();
    }

    private void watch() {
        LaunchInbox inbox = new LaunchInbox(Kvm.downloads());
        for (int round = 1; watching; round++) {
            List<LaunchInbox.Arrival> arrivals = java.util.Collections.emptyList();
            String problem = "";
            try { arrivals = inbox.poll(); }
            catch (Exception error) { problem = "KVMFuse can't read the Downloads folder. Use Choose… instead."; }
            boolean recolor = round % 3 == 0 && Ui.appearanceChanged();
            List<LaunchInbox.Arrival> found = arrivals;
            String trouble = problem;
            SwingUtilities.invokeLater(() -> {
                for (LaunchInbox.Arrival arrival : found) arrived(arrival);
                if (!trouble.equals(folderProblem)) {
                    folderProblem = trouble;
                    refresh();
                }
                Window window = SwingUtilities.getWindowAncestor(this);
                if (recolor && window != null) {
                    window.setBackground(new Color(Ui.BACKGROUND.getRGB()));
                    window.repaint();
                }
            });
            try { Thread.sleep(1500); }
            catch (InterruptedException error) { return; }
        }
    }

    void arrived(LaunchInbox.Arrival arrival) {
        if (arrival.launch == null) {
            tell("Can't use " + arrival.file.getFileName() + ": " + arrival.problem);
            return;
        }
        arrivedAt = System.currentTimeMillis();
        add(arrival.launch);
    }

    /** A new launch file replaces an earlier one for the same address, unless that console is running. */
    void add(Kvm.Launch launch) {
        consoles.removeIf(console -> !console.running() && console.file.site.equals(launch.site));
        Console console = new Console(launch);
        consoles.add(0, console);
        notice = "";
        if (logged != null && !consoles.contains(logged)) logged = null;
        focusOn(console);
    }

    void focusOn(Console console) {
        current = console;
        // An open log follows the selection.
        if (logged != null) logged = console;
        refresh();
    }

    /** Shows a message for a few seconds. */
    private void tell(String text) {
        notice = text;
        noticeEnd.setRepeats(false);
        noticeEnd.restart();
        refresh();
    }

    void remove(Console console) {
        if (console.running()) return;
        consoles.remove(console);
        if (logged == console) logged = null;
        notice = "";
        if (current == console) current = consoles.isEmpty() ? null : consoles.get(0);
        refresh();
    }

    void showLog(Console console) {
        logged = console;
        refresh();
    }

    private static void copyLog(Console console) {
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(console.log.toString()), null);
    }

    private void switchMode(Console console) {
        if (console.running()) return;
        console.direct = !console.direct;
        console.message = "";
        if (console.state == Console.State.FAILED) console.state = Console.State.READY;
        refresh();
    }

    private static boolean needsException(Console console) {
        return !console.direct && !console.running() && Kvm.exceptionState(console.file.site) == Kvm.Listed.NO;
    }

    private JComponent activity() {
        JPanel panel = Ui.surface(new BorderLayout(), Ui.WELL, null, 8);
        panel.setBorder(Ui.pad(10, 12, 10, 6));
        log.setEditable(false);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.setOpaque(false);
        log.setFont(Ui.mono(12, false));
        log.setForeground(Ui.MUTED);
        log.setCaretColor(Ui.TEXT);
        log.setSelectionColor(Ui.EDGE);
        log.setSelectedTextColor(Ui.TEXT);
        log.setBorder(null);
        JScrollPane scroller = scroller(log);
        scroller.setPreferredSize(new Dimension(1, Ui.px(140)));
        panel.add(scroller, BorderLayout.CENTER);
        JPanel holder = Ui.clear(new BorderLayout());
        holder.setBorder(Ui.pad(6, 0, 8, 0));
        holder.add(panel, BorderLayout.CENTER);
        return holder;
    }

    private static JScrollPane scroller(JComponent content) {
        JScrollPane scroller = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroller.setOpaque(false);
        scroller.getViewport().setOpaque(false);
        scroller.setBorder(null);
        scroller.setViewportBorder(null);
        JScrollBar bar = scroller.getVerticalScrollBar();
        bar.setUI(new ThinScrollBar());
        bar.setOpaque(false);
        bar.setPreferredSize(new Dimension(Ui.px(8), 0));
        bar.setUnitIncrement(Ui.px(14));
        return scroller;
    }

    /** Thin overlay scrollbar, so Windows does not draw its classic gray one. */
    private static final class ThinScrollBar extends BasicScrollBarUI {
        @Override protected JButton createDecreaseButton(int orientation) { return empty(); }
        @Override protected JButton createIncreaseButton(int orientation) { return empty(); }

        private static JButton empty() {
            JButton button = new JButton();
            button.setPreferredSize(new Dimension(0, 0));
            button.setMinimumSize(new Dimension(0, 0));
            button.setMaximumSize(new Dimension(0, 0));
            return button;
        }

        @Override protected void paintTrack(Graphics graphics, JComponent component, Rectangle bounds) { }

        @Override protected void paintThumb(Graphics graphics, JComponent component, Rectangle bounds) {
            if (bounds.isEmpty() || !scrollbar.isEnabled()) return;
            Graphics2D paint = Ui.smooth(graphics);
            paint.setColor(isThumbRollover() ? Ui.MUTED : Ui.DIM);
            float width = Ui.px(4);
            paint.fill(new RoundRectangle2D.Float(bounds.x + (bounds.width - width) / 2f, bounds.y + 2,
                    width, bounds.height - 4, width, width));
            paint.dispose();
        }
    }

    private void browse() {
        JFileChooser chooser = new JFileChooser(Kvm.downloads().toFile());
        chooser.setFileFilter(new javax.swing.filechooser.FileFilter() {
            public boolean accept(java.io.File file) { return file.isDirectory() || Kvm.looksLikeJnlp(file.toPath()); }
            public String getDescription() { return "Java Web Start launch files"; }
        });
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            select(chooser.getSelectedFile().toPath());
        }
    }

    void select(Path path) {
        try { add(Kvm.validate(path, Kvm.WINDOWS)); }
        catch (Exception error) {
            tell("Can't use " + path.getFileName() + ": " + error.getMessage());
        }
    }

    private static JLabel address(Console console) {
        JLabel label = Ui.label(console.host, Ui.sans(17, true), Ui.TEXT);
        // Long names are shortened instead of widening the window.
        label.setPreferredSize(new Dimension(1, label.getPreferredSize().height));
        label.setToolTipText(console.file.vendor + ", " + console.file.site + ", " + console.file.file.getFileName());
        return label;
    }

    private static String openLabel(Console console) {
        switch (console.state) {
            case STARTING: return "Starting…";
            case CLOSED: return "Open again";
            case FAILED: return "Try again";
            default: return "Open";
        }
    }

    /** Everything the window shows, to rebuild it only when something changed. */
    private String snapshot(long now) {
        StringBuilder key = new StringBuilder(notice).append('|').append(folderProblem).append('|').append(System.identityHashCode(logged));
        for (Console console : consoles) {
            key.append('|').append(System.identityHashCode(console)).append(console == current).append(console.state)
                    .append(console.status(now)).append(console.message).append(console.direct).append(console.direct ? null : Kvm.exceptionState(console.file.site));
        }
        return key.toString();
    }

    /** Shows the current state. Cheap to call after every change. */
    void refresh() {
        long now = System.currentTimeMillis();
        showLogText();
        String key = snapshot(now);
        if (key.equals(shown)) return;
        shown = key;
        primary = null;
        int scrolled = list == null ? 0 : list.getVerticalScrollBar().getValue();
        list = null;
        JPanel all = stack();
        Box.Filler width = (Box.Filler) Box.createHorizontalStrut(Ui.px(CONTENT + GUTTER));
        width.setAlignmentX(0);
        all.add(width);  // Same width in every state.
        line(all, consoles.isEmpty() ? emptyView() : listView(now), 0);
        String text = notice.isEmpty() ? folderProblem : notice;
        if (!text.isEmpty()) line(all, new Prose(text, Ui.NOTE), 4);
        JLabel name = Ui.label("KVMFuse", Ui.sans(13, false), Ui.MUTED);
        line(all, split(name, buttons(minor("Choose file…", "Open a launch file from another folder", this::browse),
                minor("Downloads", "Show the Downloads folder", () -> attempt(() -> Desktop.getDesktop().open(Kvm.downloads().toFile()))),
                minor("Java settings", "Open the Java Control Panel", () -> attempt(Kvm::settings)))), 4);
        for (Component part : all.getComponents()) {
            if (!(part instanceof JPanel) || ((JPanel) part).getComponent(0) instanceof JScrollPane) continue;
            ((JPanel) part).setBorder(BorderFactory.createCompoundBorder(((JPanel) part).getBorder(), Ui.pad(0, 0, 0, GUTTER)));
        }
        body.removeAll();
        body.add(all, BorderLayout.CENTER);
        revalidate();
        repaint();
        JRootPane root = getRootPane();
        if (root != null) root.setDefaultButton(primary);
        Window window = SwingUtilities.getWindowAncestor(this);
        if (window != null && window.isDisplayable()) {
            validate();
            if (window.getPreferredSize().height != window.getHeight()) window.pack();
            if (list != null) {
                list.getVerticalScrollBar().setValue(scrolled);
                if (shownSelection != current) selectedRow.scrollRectToVisible(new Rectangle(selectedRow.getSize()));
            }
            shownSelection = current;
        }
    }

    private interface Action { void run() throws Exception; }

    private void attempt(Action action) {
        try { action.run(); }
        catch (Exception error) { showError(error); }
    }

    private void showLogText() {
        String text = logged == null ? "" : logged.log.toString();
        if (text.equals(log.getText())) return;
        log.setText(text);
        log.setCaretPosition(text.length());
    }

    private void addException(Console console) {
        if (console.running()) return;
        if (JOptionPane.showConfirmDialog(this, "Allow Java applications from " + console.file.site
                + " through the exception list?\nOnly add sites you trust.", "Java exception",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        Thread thread = new Thread(() -> {
            Exception problem = null;
            try { Kvm.addException(console.file.site, line -> write(console, line)); }
            catch (Exception error) { problem = error; }
            Exception result = problem;
            SwingUtilities.invokeLater(() -> {
                refresh();
                if (result != null) showError(result);
            });
        }, "exception");
        thread.setDaemon(true);
        thread.start();
    }

    private void write(Console console, String line) {
        SwingUtilities.invokeLater(() -> {
            console.write(line);
            if (console == logged) showLogText();
        });
    }

    void openConsole(Console console) {
        if (console.running()) return;
        // A file that arrived this moment may have changed the address under the pointer.
        if (System.currentTimeMillis() - arrivedAt < 600) return;
        boolean allow = false;
        String key = console.direct + " " + console.file.site;
        if (!confirmed.contains(key)) {
            String question = "Run " + console.file.title + " from " + console.file.site + "?"
                    + (console.plain ? "\n\nThe connection is not encrypted, so the viewer could be altered on the way."
                            + "\nContinue only on a network you trust." : "")
                    + (console.file.warning.isEmpty() ? "" : "\n\n" + console.file.warning.replace(". ", ".\n"));
            if (!console.direct && Kvm.exceptionState(console.file.site) == Kvm.Listed.NO) {
                Object[] choices = {"Add exception and open", "Open without it", "Cancel"};
                int choice = JOptionPane.showOptionDialog(this, question
                        + "\n\nThis address isn't in Java's exception list, so Java may block the console."
                        + "\nAn exception stays until you remove it in Java settings. Only add servers you trust.",
                        "Open console", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[0]);
                if (choice != 0 && choice != 1) return;
                allow = choice == 0;
            } else if (JOptionPane.showConfirmDialog(this, question, "Open console",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) return;
            if (console.running() || !consoles.contains(console)) return;
            confirmed.add(key);
        }
        run(console, allow);
    }

    /** Each console runs on its own thread and in its own process, so they do not affect each other. */
    void run(Console console, boolean addException) {
        console.begin();
        current = console;
        notice = "";
        refresh();
        boolean direct = console.direct;
        Thread thread = new Thread(() -> {
            int code = 0;
            Throwable problem = null;
            try {
                if (addException) Kvm.addException(console.file.site, line -> write(console, line));
                code = Kvm.launch(console.file, false, direct, line -> write(console, line), () -> SwingUtilities.invokeLater(() -> {
                    console.opened(System.currentTimeMillis());
                    refresh();
                }));
            } catch (Throwable error) { problem = error; }
            int result = code;
            Throwable failure = problem;
            SwingUtilities.invokeLater(() -> {
                console.ended(result, failure, System.currentTimeMillis());
                refresh();
            });
        }, "console " + console.host);
        thread.start();
    }

    private void showError(Throwable error) {
        JOptionPane.showMessageDialog(this, error.getMessage() == null ? "The operation could not be completed."
                : error.getMessage(), "KVMFuse", JOptionPane.ERROR_MESSAGE);
    }
}
