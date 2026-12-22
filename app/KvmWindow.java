import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;

/** Shared look: sizes are in points and scale with the Windows display DPI. */
final class Ui {
    private Ui() { }

    /** Java 8 is not DPI-aware on Windows; the launcher sets sun.java2d.dpiaware and the UI scales itself. */
    static final float SCALE = Kvm.WINDOWS
            ? Math.max(1f, Toolkit.getDefaultToolkit().getScreenResolution() / 96f) : 1f;

    static final Color BACKGROUND = new Color(0x14171C);
    static final Color PANEL = new Color(0x1C2027);
    static final Color EDGE = new Color(0x2A303A);
    static final Color WELL = new Color(0x0F1216);
    static final Color TEXT = new Color(0xE9EDF2);
    static final Color MUTED = new Color(0x8B95A4);
    static final Color DIM = new Color(0x5D6673);
    static final Color ACCENT = new Color(0x3DD9E0);
    static final Color ON_ACCENT = new Color(0x06262A);
    static final Color GOOD = new Color(0x4ADE80);
    static final Color WARN = new Color(0xF5A524);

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

/** Rounded-rectangle button: a cyan primary action, or a quiet one that only fills on hover. */
final class ActionButton extends JButton {
    private static final long serialVersionUID = 1L;
    private final boolean primary;

    ActionButton(String text, boolean primary) {
        super(text);
        this.primary = primary;
        setFont(Ui.sans(primary ? 14 : 13, true));
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setRolloverEnabled(true);
        setBorder(primary ? Ui.pad(11, 22, 11, 22) : Ui.pad(7, 12, 7, 12));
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
        float arc = Ui.px(primary ? 20 : 16);
        RoundRectangle2D shape = new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), arc, arc);
        Color text;
        if (primary) {
            paint.setColor(!enabled ? Ui.PANEL : model.isPressed() ? new Color(0x2BB8BF)
                    : model.isRollover() ? new Color(0x63E4EA) : Ui.ACCENT);
            paint.fill(shape);
            text = enabled ? Ui.ON_ACCENT : Ui.DIM;
        } else {
            int alpha = !enabled ? 0 : model.isPressed() ? 34 : model.isRollover() ? 22 : 10;
            paint.setColor(new Color(255, 255, 255, alpha));
            paint.fill(shape);
            text = enabled ? Ui.TEXT : Ui.DIM;
        }
        if (isFocusOwner() && enabled && Ui.keyboard) {
            paint.setColor(primary ? Ui.TEXT : Ui.ACCENT);
            paint.setStroke(new BasicStroke(Ui.px(1.5)));
            float inset = Ui.px(1);
            paint.draw(new RoundRectangle2D.Float(inset, inset, getWidth() - 2 * inset, getHeight() - 2 * inset, arc, arc));
        }
        paint.setFont(getFont());
        paint.setColor(text);
        FontMetrics metrics = paint.getFontMetrics();
        String label = getText();
        float x = (float) (getWidth() - metrics.getStringBounds(label, paint).getWidth()) / 2f;
        float y = (getHeight() - metrics.getAscent() - metrics.getDescent()) / 2f + metrics.getAscent();
        paint.drawString(label, x, y);
        paint.dispose();
    }
}

/** Small tinted tag, such as "HTTPS" or "Legacy TLS". */
final class Tag extends JComponent {
    private static final long serialVersionUID = 1L;
    private String text = "";
    private Color color = Ui.MUTED;

    Tag() { setFont(Ui.sans(11, true)); }

    void set(String text, Color color) {
        this.text = text;
        this.color = color;
        setVisible(!text.isEmpty());
        revalidate();
        repaint();
    }

    @Override public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        return new Dimension(metrics.stringWidth(text) + Ui.px(text.isEmpty() ? 0 : 18), Ui.px(20));
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D paint = Ui.smooth(graphics);
        float arc = Ui.px(10);
        paint.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 34));
        paint.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), arc, arc));
        paint.setFont(getFont());
        paint.setColor(color);
        FontMetrics metrics = paint.getFontMetrics();
        paint.drawString(text, Ui.px(9), (getHeight() - metrics.getAscent() - metrics.getDescent()) / 2f + metrics.getAscent());
        paint.dispose();
    }
}

/** The app icon, drawn from its full-size image at paint time so it stays sharp on Retina screens. */
final class AppMark extends JComponent {
    private static final long serialVersionUID = 1L;
    private final Image image;

    AppMark(double size) {
        URL resource = KvmWindow.class.getResource("/icon.png");
        image = resource == null ? null : new ImageIcon(resource).getImage();
        setPreferredSize(new Dimension(Ui.px(size), Ui.px(size)));
    }

    @Override protected void paintComponent(Graphics graphics) {
        if (image == null) return;
        Graphics2D paint = Ui.smooth(graphics);
        paint.drawImage(image, 0, 0, getWidth(), getHeight(), null);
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
            // Run the dark surface under a transparent title bar.
            getRootPane().putClientProperty("apple.awt.fullWindowContent", Boolean.TRUE);
            getRootPane().putClientProperty("apple.awt.transparentTitleBar", Boolean.TRUE);
        }
        KvmPanel panel = new KvmPanel(Kvm.MAC ? 26 : 0);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (panel.isBusy()) {
                    JOptionPane.showMessageDialog(KvmWindow.this, "Close the console before closing the launcher.");
                } else {
                    dispose();
                }
            }
        });
        setContentPane(panel);
        getRootPane().setDefaultButton(panel.defaultButton());
        setBackground(Ui.BACKGROUND);
        if (Kvm.MAC) setTitle("");  // The title would sit dark-on-dark over the content.
        pack();
        setSize(Math.max(getWidth(), Ui.px(500)), getHeight());
        setMinimumSize(getSize());
        setLocationRelativeTo(null);
        panel.selectLatest();
    }
}

final class KvmPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    /** BMC launch files usually carry a short-lived session; flag older ones. */
    private static final long STALE_MINUTES = 10;

    private final JLabel vendor = Ui.label(" ", Ui.sans(11, true), Ui.MUTED);
    private final Tag security = new Tag();
    private final Tag compatibility = new Tag();
    private final JLabel host = Ui.label(" ", Ui.mono(24, true), Ui.TEXT);
    private final JLabel meta = Ui.label(" ", Ui.sans(12, false), Ui.MUTED);
    private final JLabel fileName = Ui.label(" ", Ui.sans(13, true), Ui.TEXT);
    private final JLabel fileAge = Ui.label(" ", Ui.sans(12, false), Ui.MUTED);
    private final JTextArea log = new JTextArea(4, 40);
    private final JButton latest = new ActionButton("Latest", false);
    private final JButton browse = new ActionButton("Browse…", false);
    private final JButton add = new ActionButton("Add exception", false);
    private final JButton settings = new ActionButton("Java settings", false);
    private final JButton open = new ActionButton("Open console", true);
    private Kvm.Launch selected;
    private boolean busy;

    KvmPanel(int titleBar) {
        super(new BorderLayout(0, Ui.px(14)));
        setBackground(Ui.BACKGROUND);
        setBorder(Ui.pad(16 + titleBar, 20, 18, 20));
        add(header(), BorderLayout.NORTH);
        JPanel body = Ui.clear(new BorderLayout(0, Ui.px(12)));
        body.add(target(), BorderLayout.NORTH);
        body.add(activity(), BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);
        add(footer(), BorderLayout.SOUTH);

        latest.addActionListener(event -> selectLatest());
        browse.addActionListener(event -> browse());
        open.addActionListener(event -> openConsole());
        add.addActionListener(event -> addException());
        settings.addActionListener(event -> {
            try { Kvm.settings(); }
            catch (Exception error) { showError(error); }
        });
        latest.setToolTipText("Use the newest console file in Downloads");
        add.setToolTipText("Add this management address to the Java exception list");
        settings.setToolTipText("Open the Java Control Panel");
        new Timer(30000, event -> showAge()).start();
    }

    boolean isBusy() { return busy; }
    JButton defaultButton() { return open; }

    private JPanel header() {
        JPanel header = Ui.clear(new BorderLayout(Ui.px(10), 0));
        JPanel mark = Ui.clear(new GridBagLayout());
        mark.add(new AppMark(26));
        header.add(mark, BorderLayout.WEST);
        header.add(Ui.label("KVMFuse", Ui.sans(17, true), Ui.TEXT), BorderLayout.CENTER);
        JPanel tools = Ui.clear(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        tools.add(settings);
        header.add(tools, BorderLayout.EAST);
        return header;
    }

    /** The console being opened: vendor, host, transport and the launch file it came from. */
    private JPanel target() {
        JPanel panel = Ui.surface(new BorderLayout(0, Ui.px(14)), Ui.PANEL, Ui.EDGE, 12);
        panel.setBorder(Ui.pad(16, 18, 14, 18));

        JPanel top = Ui.clear(new BorderLayout(Ui.px(8), 0));
        top.add(vendor, BorderLayout.CENTER);
        JPanel tags = Ui.clear(new FlowLayout(FlowLayout.RIGHT, Ui.px(6), 0));
        tags.add(compatibility);
        tags.add(security);
        top.add(tags, BorderLayout.EAST);

        JPanel address = Ui.clear(new BorderLayout(0, Ui.px(4)));
        address.add(top, BorderLayout.NORTH);
        address.add(host, BorderLayout.CENTER);
        address.add(meta, BorderLayout.SOUTH);
        panel.add(address, BorderLayout.NORTH);

        JComponent rule = new JComponent() {
            private static final long serialVersionUID = 1L;
            @Override protected void paintComponent(Graphics graphics) {
                graphics.setColor(Ui.EDGE);
                graphics.fillRect(0, 0, getWidth(), 1);
            }
        };
        rule.setPreferredSize(new Dimension(1, 1));
        panel.add(rule, BorderLayout.CENTER);

        JPanel file = Ui.clear(new BorderLayout(Ui.px(10), 0));
        JPanel names = Ui.clear(new BorderLayout(0, Ui.px(1)));
        names.add(fileName, BorderLayout.NORTH);
        names.add(fileAge, BorderLayout.SOUTH);
        file.add(names, BorderLayout.CENTER);
        JPanel buttons = Ui.clear(new FlowLayout(FlowLayout.RIGHT, Ui.px(4), 0));
        buttons.add(latest);
        buttons.add(browse);
        JPanel middle = Ui.clear(new GridBagLayout());
        middle.add(buttons);
        file.add(middle, BorderLayout.EAST);
        panel.add(file, BorderLayout.SOUTH);
        return panel;
    }

    /** Terminal-style log well. */
    private JComponent activity() {
        JPanel well = Ui.surface(new BorderLayout(), Ui.WELL, null, 10);
        well.setBorder(Ui.pad(12, 14, 12, 8));
        log.setEditable(false);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.setOpaque(false);
        log.setFont(Ui.mono(12, false));
        log.setForeground(Ui.MUTED);
        log.setCaretColor(Ui.TEXT);
        log.setSelectionColor(new Color(0x1F4A50));
        log.setSelectedTextColor(Ui.TEXT);
        log.setBorder(null);
        JScrollPane scroller = new JScrollPane(log, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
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
        well.add(scroller, BorderLayout.CENTER);
        return well;
    }

    private JPanel footer() {
        JPanel footer = Ui.clear(new BorderLayout());
        JPanel left = Ui.clear(new GridBagLayout());
        left.add(add);
        footer.add(left, BorderLayout.WEST);
        footer.add(open, BorderLayout.EAST);
        return footer;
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
            paint.setColor(new Color(255, 255, 255, isThumbRollover() ? 80 : 45));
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

    void selectLatest() {
        try { showSelection(Kvm.latest()); }
        catch (Exception error) { clearSelection(error.getMessage()); }
    }

    private void select(Path file) {
        try { showSelection(Kvm.validate(file, Kvm.WINDOWS)); }
        catch (Exception error) { clearSelection(error.getMessage()); }
    }

    private void showSelection(Kvm.Launch launch) {
        selected = launch;
        java.net.URI site = java.net.URI.create(launch.site);
        boolean plain = "http".equals(site.getScheme());
        vendor.setText(launch.vendor.toUpperCase(Locale.ROOT));
        security.set(plain ? "HTTP · not encrypted" : "HTTPS", plain ? Ui.WARN : Ui.GOOD);
        compatibility.set(launch.legacyTls ? "Legacy TLS" : "", Ui.MUTED);
        compatibility.setToolTipText(launch.legacyTls
                ? "TLS 1.0/1.1 and RSA key exchange are allowed for this viewer only." : null);
        host.setFont(Ui.mono(24, true));
        host.setForeground(Ui.TEXT);
        host.setText(site.getHost());
        host.setToolTipText(launch.site);
        StringBuilder details = new StringBuilder("Port ").append(site.getPort());
        if (launch.kvmPort > 0) details.append("  ·  KVM ").append(launch.kvmPort);
        if (launch.mediaPort > 0) details.append("  ·  Media ").append(launch.mediaPort);
        details.append("  ·  ").append(launch.title);
        meta.setText(details.toString());
        meta.setToolTipText(details.toString());
        fileName.setText(launch.file.getFileName().toString());
        fileName.setToolTipText(launch.file.toString());
        showAge();
        log.setText("");
        note("Check the address, then open the console.");
        if (!launch.warning.isEmpty()) note("Warning: " + launch.warning);
        updateButtons();
    }

    private void clearSelection(String message) {
        selected = null;
        vendor.setText("NO CONSOLE FILE");
        security.set("", Ui.MUTED);
        compatibility.set("", Ui.MUTED);
        host.setFont(Ui.sans(19, true));
        host.setForeground(Ui.MUTED);
        host.setText("Waiting for a launch file");
        host.setToolTipText(null);
        meta.setText("Download the console file from your BMC's web page.");
        meta.setToolTipText(null);
        fileName.setText("Nothing selected");
        fileName.setToolTipText(null);
        fileAge.setText("KVMFuse picks the newest one in Downloads");
        fileAge.setForeground(Ui.DIM);
        log.setText("");
        note(message == null ? "Download a fresh console file from your management interface." : message);
        updateButtons();
    }

    /** "Downloads · 4 min ago", turning amber once the file is old enough that the BMC session may be gone. */
    private void showAge() {
        Kvm.Launch launch = selected;
        if (launch == null) return;
        Path parent = launch.file.getParent();
        String where = parent == null || parent.getFileName() == null ? "" : parent.getFileName() + "  ·  ";
        long minutes;
        try { minutes = (System.currentTimeMillis() - Files.getLastModifiedTime(launch.file).toMillis()) / 60000; }
        catch (Exception error) { minutes = -1; }
        String age = minutes < 0 ? "" : minutes < 1 ? "just now" : minutes < 60 ? minutes + " min ago"
                : minutes < 48 * 60 ? (minutes / 60) + " h ago" : (minutes / 1440) + " days ago";
        boolean stale = minutes >= STALE_MINUTES;
        fileAge.setText(where + age + (stale ? "  ·  may have expired" : ""));
        fileAge.setForeground(stale ? Ui.WARN : Ui.MUTED);
    }

    private void note(String line) {
        if (log.getDocument().getLength() > 0) log.append("\n");
        log.append("› " + line);
    }

    private void updateButtons() {
        browse.setEnabled(!busy);
        latest.setEnabled(!busy);
        settings.setEnabled(!busy);
        open.setEnabled(!busy && selected != null);
        add.setEnabled(!busy && selected != null);
        open.setText(busy ? "Console open…" : "Open console");
        revalidate();
    }

    private void openConsole() {
        Kvm.Launch file = selected;
        if (file == null) return;
        String warning = file.site.startsWith("http://") ? "\n\nThis BMC serves the viewer over unencrypted HTTP." : "";
        if (JOptionPane.showConfirmDialog(this, "Run " + file.title + " from " + file.site + "?" + warning,
                "Confirm console", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) return;
        work("Starting console…", "Console closed.", log -> Kvm.launch(file, false, log));
    }

    private void addException() {
        Kvm.Launch file = selected;
        if (file == null) return;
        if (JOptionPane.showConfirmDialog(this, "Allow Java applications from " + file.site
                + " through the exception list?\nOnly add sites you trust.", "Java exception",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        work("Updating Java exception list…", "Java exception list checked.", log -> Kvm.addException(file.site, log));
    }

    @FunctionalInterface private interface Task { void run(Consumer<String> log) throws Exception; }

    private void work(String initial, String complete, Task task) {
        busy = true;
        log.setText("");
        note(initial);
        updateButtons();
        new SwingWorker<Void, String>() {
            @Override protected Void doInBackground() throws Exception {
                task.run(line -> publish(line));
                return null;
            }
            @Override protected void process(List<String> lines) {
                for (String line : lines) note(line);
                int extra = log.getDocument().getLength() - 16000;
                if (extra > 0) log.replaceRange("", 0, extra);
                log.setCaretPosition(log.getDocument().getLength());
            }
            @Override protected void done() {
                try {
                    get();
                    note(complete);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    showError(error);
                } catch (ExecutionException error) {
                    showError(error.getCause());
                } finally {
                    busy = false;
                    updateButtons();
                }
            }
        }.execute();
    }

    private void showError(Throwable error) {
        String message = error.getMessage() == null ? "The operation could not be completed." : error.getMessage();
        note(message);
        JOptionPane.showMessageDialog(this, message, "KVMFuse", JOptionPane.ERROR_MESSAGE);
    }
}
