package org.figuramc.figura.backend2;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.utils.FiguraText;
import org.figuramc.figura.utils.PlatformUtils;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ReFigura's own updates (1.5.24): the latest release on GitHub (Codeberg when GitHub does not answer) against the
 * running version, a chat line when a world is joined, and, in the install mode, the new jar downloaded next to the
 * running one under a name Fabric does not load and swapped in after the game closes (Windows keeps the running jar
 * locked, so a hidden PowerShell waits for this process to exit). Never two ReFigura jars in the mods folder.
 * Figura's own version check (update_channel) asks the official backend about the original mod, not this one.
 */
public final class ReFiguraUpdater {
    // The list rather than releases/latest: releases for different Minecraft versions sit side by side, and the
    // newest release may have no jar for the version this runs on, so the newest release with a jar for it is wanted.
    private static final String[] RELEASE_APIS = {
            "https://api.github.com/repos/GlamArdor/refigura/releases?per_page=20",
            "https://codeberg.org/api/v1/repos/Glam_Ardor/refigura/releases?limit=20"
    };
    public static final String RELEASES_PAGE = "https://github.com/GlamArdor/refigura/releases/latest";
    /** Added to the downloaded jar's name until it is swapped in: not a .jar, so Fabric skips it. */
    private static final String PENDING_SUFFIX = ".refigura-update";
    private static final Pattern FORK_VERSION = Pattern.compile("refigura\\.(\\d+(?:\\.\\d+)*)");
    /** The Minecraft version in the mod's own version, "0.1.6+26.3-refigura.1.5.31" -> "26.3". */
    private static final Pattern MINECRAFT_VERSION = Pattern.compile("\\+([\\d.]+)-refigura");

    public enum State {NONE, AVAILABLE, DOWNLOADING, DOWNLOADED}

    private static volatile State state = State.NONE;
    private static volatile String latest;
    private static volatile String releaseUrl = RELEASES_PAGE;
    private static volatile Path pendingJar, finalJar, runningJar;
    private static boolean swapHooked, announced;
    /** The title screen panel was closed with Confirm or Later: not shown again this launch. */
    private static boolean panelClosed;
    private static volatile long downloadedBytes, totalBytes;
    /** The check (and in the install mode the download) is over, whatever came of it. */
    private static volatile boolean checkDone;
    private static int announceTicks = -1;

    private ReFiguraUpdater() {
    }

    /** At client start: the check runs on its own thread, the game does not wait for the network. */
    public static void start() {
        if (Configs.REFIGURA_UPDATES.value == 0 || (FabricLoader.getInstance().isDevelopmentEnvironment() && System.getProperty(TEST_JAR) == null)) {
            FiguraMod.LOGGER.info("ReFigura update check is off");
            return;
        }
        TitlePanel.register();
        Thread thread = new Thread(ReFiguraUpdater::check, "ReFigura update check");
        thread.setDaemon(true);
        thread.start();
    }

    /** Game test (update): the version this pretends to be and the jar it pretends to run from. */
    public static final String TEST_VERSION = "refigura.update.version", TEST_JAR = "refigura.update.jar";

    public static State state() {
        return state;
    }

    /** Game test: the panel as it is halfway through a download, or back to downloaded. */
    public static void showProgressForTest(boolean downloading) {
        if (downloading) {
            totalBytes = 3_000_000;
            downloadedBytes = 1_350_000;
            state = State.DOWNLOADING;
        } else {
            state = State.DOWNLOADED;
        }
    }

    /** Game test: the whole check on the calling thread. */
    public static void checkNow() {
        TitlePanel.register();
        check();
    }

    public static String currentVersion() {
        String test = System.getProperty(TEST_VERSION);
        if (test != null)
            return test;
        Matcher m = FORK_VERSION.matcher(PlatformUtils.getFiguraModVersionString());
        return m.find() ? m.group(1) : null;
    }

    /** Positive when a is newer than b, by the numbers between the dots. */
    public static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (p != q)
                return Integer.compare(p, q);
        }
        return 0;
    }

    private static void check() {
        try {
            String current = currentVersion();
            FiguraMod.LOGGER.info("ReFigura update check: this is {}", current);
            if (current == null)
                return;
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            JsonObject release = null;
            for (String api : RELEASE_APIS) {
                try {
                    HttpResponse<String> response = http.send(request(api).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if (response.statusCode() == 200) {
                        release = newestFor(JsonParser.parseString(response.body()).getAsJsonArray());
                        if (release == null)
                            FiguraMod.LOGGER.info("ReFigura update check: no release has a jar for Minecraft {}", minecraftVersion());
                        break;
                    }
                    FiguraMod.LOGGER.warn("ReFigura update check: {} answered {}", api, response.statusCode());
                } catch (Throwable e) {
                    FiguraMod.LOGGER.warn("ReFigura update check: {} did not answer", api, e);
                }
            }
            if (release == null || !release.has("tag_name"))
                return;
            String tag = release.get("tag_name").getAsString();
            String version = releaseVersion(tag);
            if (!version.matches("\\d+(\\.\\d+)*") || compare(version, current) <= 0) {
                FiguraMod.LOGGER.info("ReFigura update check: the latest release is {}, nothing to do", tag);
                return;
            }
            latest = version;
            if (release.has("html_url"))
                releaseUrl = release.get("html_url").getAsString();
            state = State.AVAILABLE;
            FiguraMod.LOGGER.info("ReFigura {} is out (this is {})", version, current);

            if (Configs.REFIGURA_UPDATES.value == 2)
                download(http, release, version);
        } catch (Throwable e) {
            FiguraMod.LOGGER.warn("ReFigura update check failed", e);
        } finally {
            checkDone = true;
        }
    }

    /** The Minecraft version this jar was built for, as its name carries it. */
    static String minecraftVersion() {
        Matcher m = MINECRAFT_VERSION.matcher(PlatformUtils.getFiguraModVersionString());
        return m.find() ? m.group(1) : null;
    }

    /** A jar of the release made for this Minecraft version, or null. Sources jars are not candidates. */
    private static JsonObject jarFor(JsonObject release) {
        String minecraft = minecraftVersion();
        if (minecraft == null || !release.has("assets"))
            return null;
        for (JsonElement element : release.getAsJsonArray("assets")) {
            JsonObject a = element.getAsJsonObject();
            String name = a.get("name").getAsString();
            if (name.endsWith(".jar") && !name.endsWith("-sources.jar") && name.matches("[\\w.+-]+")
                    && name.contains("+" + minecraft + "-refigura"))
                return a;
        }
        return null;
    }

    /** The newest published release with a jar for this Minecraft version; the APIs list newest first. */
    private static JsonObject newestFor(JsonArray releases) {
        for (JsonElement element : releases) {
            JsonObject release = element.getAsJsonObject();
            if (flag(release, "draft") || flag(release, "prerelease"))
                continue;
            if (release.has("tag_name") && jarFor(release) != null)
                return release;
        }
        return null;
    }

    private static boolean flag(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    /** "v1.5.31" and "v1.5.31+26.4" -> "1.5.31": the Minecraft version in a tag only tells the releases apart. */
    static String releaseVersion(String tag) {
        String version = tag.startsWith("v") ? tag.substring(1) : tag;
        int plus = version.indexOf('+');
        return plus < 0 ? version : version.substring(0, plus);
    }

    private static HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "ReFigura/" + currentVersion() + " (update check)")
                .header("Accept", "application/json");
    }

    private static void download(HttpClient http, JsonObject release, String version) throws Exception {
        Path running = ownJar();
        if (running == null)
            return;
        // Only a jar for the Minecraft version this runs on: one for another version would not even start.
        JsonObject asset = jarFor(release);
        if (asset == null)
            return;
        String name = asset.get("name").getAsString();
        Path dir = running.getParent();
        Path target = dir.resolve(name);
        if (target.equals(running))
            return;
        Path pending = dir.resolve(name + PENDING_SUFFIX);
        String sha256 = null;
        if (asset.has("digest") && !asset.get("digest").isJsonNull()) {
            String digest = asset.get("digest").getAsString();
            if (digest.startsWith("sha256:"))
                sha256 = digest.substring(7).toLowerCase(Locale.ROOT);
        }
        long size = asset.has("size") ? asset.get("size").getAsLong() : -1;

        // an earlier launch may have downloaded it already and the swap did not happen (the game was killed)
        if (!Files.isRegularFile(pending) || !matches(pending, sha256, size)) {
            Path part = dir.resolve(name + PENDING_SUFFIX + ".part");
            HttpRequest get = request(asset.get("browser_download_url").getAsString()).setHeader("Accept", "application/octet-stream").build();
            totalBytes = size;
            downloadedBytes = 0;
            state = State.DOWNLOADING;
            HttpResponse<InputStream> response = http.send(get, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body(); var out = Files.newOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    downloadedBytes += n;
                }
            }
            if (response.statusCode() != 200 || !matches(part, sha256, size)) {
                state = State.AVAILABLE;
                Files.deleteIfExists(part);
                FiguraMod.LOGGER.warn("ReFigura update: the download of {} did not match the release (status {})", name, response.statusCode());
                return;
            }
            Files.move(part, pending, StandardCopyOption.REPLACE_EXISTING);
        }
        // older pending downloads left by earlier versions of this updater
        try (var others = Files.list(dir)) {
            others.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("refigura-") && (n.endsWith(PENDING_SUFFIX) || n.endsWith(PENDING_SUFFIX + ".part")) && !p.equals(pending);
            }).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        }
        pendingJar = pending;
        finalJar = target;
        runningJar = running;
        state = State.DOWNLOADED;
        hookSwap();
        FiguraMod.LOGGER.info("ReFigura {} downloaded, it replaces {} when the game closes", version, running.getFileName());
    }

    private static boolean matches(Path file, String sha256, long size) throws Exception {
        if (size >= 0 && Files.size(file) != size)
            return false;
        if (sha256 == null)
            return size >= 0;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; )
                md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest()).equals(sha256);
    }

    /** The jar this mod was loaded from, when it is a plain jar file in a folder (not the dev classes). */
    private static Path ownJar() {
        String test = System.getProperty(TEST_JAR);
        if (test != null)
            return Path.of(test).toAbsolutePath();
        try {
            ModContainer mod = FabricLoader.getInstance().getModContainer(FiguraMod.MOD_ID).orElse(null);
            if (mod == null || mod.getOrigin().getKind() != net.fabricmc.loader.api.metadata.ModOrigin.Kind.PATH)
                return null;
            for (Path path : mod.getOrigin().getPaths()) {
                if (Files.isRegularFile(path) && path.getFileName().toString().endsWith(".jar"))
                    return path.toAbsolutePath();
            }
        } catch (Exception e) {
            FiguraMod.LOGGER.warn("ReFigura update: could not find its own jar", e);
        }
        return null;
    }

    private static synchronized void hookSwap() {
        if (swapHooked)
            return;
        swapHooked = true;
        Runtime.getRuntime().addShutdownHook(new Thread(ReFiguraUpdater::swap, "ReFigura update swap"));
    }

    /**
     * At exit: the game's own java runs ReFiguraSwap from a temp folder, which waits for this process to end (Windows
     * keeps the running jar locked till then), deletes the old jar and renames the new one. No scripts or shells.
     */
    private static void swap() {
        Path pending = pendingJar, target = finalJar, running = runningJar;
        if (pending == null || !Files.isRegularFile(pending) || running == null)
            return;
        // switched off in the settings or in the menu window after the download: the download goes
        if (Configs.REFIGURA_UPDATES.value != 2) {
            try {
                Files.deleteIfExists(pending);
            } catch (Exception ignored) {
            }
            return;
        }
        try {
            Path classes = Files.createTempDirectory("refigura-update");
            Path classFile = classes.resolve(ReFiguraSwap.class.getName().replace('.', '/') + ".class");
            Files.createDirectories(classFile.getParent());
            try (InputStream in = ReFiguraUpdater.class.getResourceAsStream("ReFiguraSwap.class")) {
                if (in == null)
                    throw new IllegalStateException("ReFiguraSwap.class not found in the jar");
                Files.copy(in, classFile, StandardCopyOption.REPLACE_EXISTING);
            }
            Path log = PlatformUtils.getGameDir().resolve("logs").resolve("refigura-update.log");
            new ProcessBuilder(javaCommand(), "-Xmx32m", "-cp", classes.toString(), ReFiguraSwap.class.getName(),
                    Long.toString(ProcessHandle.current().pid()), running.toString(), pending.toString(), target.toString(), log.toString())
                    .redirectInput(ProcessBuilder.Redirect.from(nullFile()))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (Exception e) {
            // the downloaded jar stays, the next launch tries again
            System.err.println("ReFigura update swap failed: " + e);
        }
    }

    /** The java running the game (javaw on Windows: no console window). */
    private static String javaCommand() {
        String command = ProcessHandle.current().info().command().orElse(null);
        if (command != null && Files.isRegularFile(Path.of(command)))
            return command;
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "javaw.exe" : "java").toString();
    }

    private static java.io.File nullFile() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        return new java.io.File(windows ? "NUL" : "/dev/null");
    }

    /** The menu window's "do not update by itself": the setting goes to "tell me" and the download is dropped. */
    public static void stopAutoInstall() {
        Configs.REFIGURA_UPDATES.value = Configs.REFIGURA_UPDATES.tempValue = 1;
        org.figuramc.figura.config.ConfigManager.saveConfig();
        Path pending = pendingJar;
        pendingJar = null;
        state = State.AVAILABLE;
        try {
            if (pending != null)
                Files.deleteIfExists(pending);
        } catch (Exception ignored) {
        }
    }

    // -- telling the player -- //

    /** On joining a world: the line comes a few seconds later, after what the server says on join. */
    public static void onJoin() {
        if (!announced)
            announceTicks = 100;
    }

    public static void tick() {
        if (announceTicks < 0 || --announceTicks > 0)
            return;
        announceTicks = -1;
        State s = state;
        if (s == State.NONE || s == State.DOWNLOADING || announced)
            return;
        announced = true;

        String url = releaseUrl;
        Component link = FiguraText.of(s == State.DOWNLOADED ? "refigura.update.changes" : "refigura.update.download")
                .withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true)
                        .withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(url))));
        Component text = s == State.DOWNLOADED
                ? FiguraText.of("refigura.update.downloaded", latest, currentVersion())
                : FiguraText.of("refigura.update.available", latest, currentVersion());
        FiguraMod.sendChatMessage(Component.empty()
                .append(Component.literal("[ReFigura] ").withStyle(ChatFormatting.RED))
                .append(text.copy().withStyle(ChatFormatting.WHITE))
                .append(" ")
                .append(link));
    }

    /**
     * At the top of the title screen over the logo (the only part of it nothing is clicked on), centered: the download's progress, then what was downloaded with
     * Confirm, What's new and Turn off auto-update (Download and Later in the "tell me" mode). Drawn into the screen
     * itself, so nothing is covered and the title screen the game opens after loading gets it too.
     */
    private static final class TitlePanel {
        private static final int LINE = 10, BUTTON_H = 16, GAP = 3, TOP = 4;
        /** The text's height last drawn, for where the buttons go. */
        private static int textHeight;

        private static boolean registered;

        static void register() {
            if (registered)
                return;
            registered = true;
            net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
                if (screen instanceof net.minecraft.client.gui.screens.TitleScreen)
                    attach(screen);
            });
        }

        private static void attach(net.minecraft.client.gui.screens.Screen screen) {
            net.minecraft.client.gui.components.Button confirm = button("refigura.update.ok", () -> panelClosed = true);
            net.minecraft.client.gui.components.Button changes = button("refigura.update.changes", TitlePanel::openUrl);
            net.minecraft.client.gui.components.Button stop = button("refigura.update.stop", () -> {
                stopAutoInstall();
                panelClosed = true;
            });
            net.minecraft.client.gui.components.Button download = button("refigura.update.download", () -> {
                openUrl();
                panelClosed = true;
            });
            net.minecraft.client.gui.components.Button later = button("refigura.update.later", () -> panelClosed = true);
            net.minecraft.client.gui.components.Button[] all = {confirm, changes, stop, download, later};
            net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen).addAll(java.util.List.of(all));

            net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.beforeExtract(screen).register((s, gui, mouseX, mouseY, delta) -> {
                State st = panelClosed ? State.NONE : state;
                net.minecraft.client.gui.components.Button[] shown = st == State.DOWNLOADED ? new net.minecraft.client.gui.components.Button[]{confirm, changes, stop}
                        : st == State.AVAILABLE && checkDone ? new net.minecraft.client.gui.components.Button[]{download, later}
                        : new net.minecraft.client.gui.components.Button[0];
                for (var b : all)
                    b.visible = false;
                int rowWidth = -GAP;
                for (var b : shown)
                    rowWidth += b.getWidth() + GAP;
                int x = (s.width - rowWidth) / 2;
                int y = TOP + textHeight + GAP;
                for (var b : shown) {
                    b.visible = true;
                    b.setX(x);
                    b.setY(y);
                    x += b.getWidth() + GAP;
                }
            });
            net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(screen).register((s, gui, mouseX, mouseY, delta) -> {
                State st = panelClosed ? State.NONE : state;
                Component text;
                if (st == State.DOWNLOADING) {
                    long total = totalBytes, done = downloadedBytes;
                    String progress = total > 0 ? Math.min(100, done * 100 / total) + "%" : (done / 1024) + " KB";
                    text = FiguraText.of("refigura.update.downloading", latest, progress);
                } else if (st == State.DOWNLOADED) {
                    text = FiguraText.of("refigura.update.window.downloaded", latest, currentVersion());
                } else if (st == State.AVAILABLE && checkDone) {
                    text = FiguraText.of("refigura.update.window.available", latest, currentVersion());
                } else {
                    return;
                }
                net.minecraft.client.gui.Font font = net.fabricmc.fabric.api.client.screen.v1.Screens.getFont(s);
                java.util.List<net.minecraft.util.FormattedCharSequence> lines = font.split(text, Math.min(s.width - 20, 420));
                textHeight = lines.size() * LINE;
                int y = TOP;
                int w = 0;
                for (var line : lines)
                    w = Math.max(w, font.width(line));
                gui.fill((s.width - w) / 2 - 3, y - 3, (s.width + w) / 2 + 3, y + textHeight, 0x90000000);
                for (var line : lines) {
                    gui.text(font, line, (s.width - font.width(line)) / 2, y, 0xFFFFFFFF);
                    y += LINE;
                }
                // the title screen draws its logo after the widgets: the buttons again, over it
                for (var b : all)
                    if (b.visible)
                        b.extractRenderState(gui, mouseX, mouseY, delta);
            });
        }

        private static net.minecraft.client.gui.components.Button button(String key, Runnable action) {
            Component label = FiguraText.of(key);
            int width = net.minecraft.client.Minecraft.getInstance().font.width(label) + 16;
            net.minecraft.client.gui.components.Button b = net.minecraft.client.gui.components.Button.builder(label, x -> action.run())
                    .bounds(0, 0, width, BUTTON_H).build();
            b.visible = false;
            return b;
        }

        private static void openUrl() {
            com.mojang.blaze3d.Blaze3D.openUri(URI.create(releaseUrl));
        }
    }
}
