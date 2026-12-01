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
    private static final String[] RELEASE_APIS = {
            "https://api.github.com/repos/GlamArdor/refigura/releases/latest",
            "https://codeberg.org/api/v1/repos/Glam_Ardor/refigura/releases/latest"
    };
    public static final String RELEASES_PAGE = "https://github.com/GlamArdor/refigura/releases/latest";
    /** Added to the downloaded jar's name until it is swapped in: not a .jar, so Fabric skips it. */
    private static final String PENDING_SUFFIX = ".refigura-update";
    private static final Pattern FORK_VERSION = Pattern.compile("refigura\\.(\\d+(?:\\.\\d+)*)");

    public enum State {NONE, AVAILABLE, DOWNLOADED}

    private static volatile State state = State.NONE;
    private static volatile String latest;
    private static volatile String releaseUrl = RELEASES_PAGE;
    private static volatile Path pendingJar, finalJar, runningJar;
    private static boolean swapHooked, announced, windowShown;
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
        Thread thread = new Thread(ReFiguraUpdater::check, "ReFigura update check");
        thread.setDaemon(true);
        thread.start();
    }

    /** Game test (update): the version this pretends to be and the jar it pretends to run from. */
    public static final String TEST_VERSION = "refigura.update.version", TEST_JAR = "refigura.update.jar";

    public static State state() {
        return state;
    }

    /** Game test: the whole check on the calling thread. */
    public static void checkNow() {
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
                        release = JsonParser.parseString(response.body()).getAsJsonObject();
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
            String version = tag.startsWith("v") ? tag.substring(1) : tag;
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
        JsonObject asset = null;
        JsonArray assets = release.has("assets") ? release.getAsJsonArray("assets") : new JsonArray();
        for (JsonElement element : assets) {
            JsonObject a = element.getAsJsonObject();
            String name = a.get("name").getAsString();
            if (name.endsWith(".jar") && !name.endsWith("-sources.jar") && name.matches("[\\w.+-]+")) {
                asset = a;
                break;
            }
        }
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
            HttpResponse<Path> response = http.send(get, HttpResponse.BodyHandlers.ofFile(part));
            if (response.statusCode() != 200 || !matches(part, sha256, size)) {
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

    /**
     * Once per launch, on the title screen when the check is over: a window saying what was found and what happens
     * to it, so nobody wonders what the game downloaded. In a world the chat line says it instead.
     */
    private static void showWindow() {
        if (windowShown || !checkDone)
            return;
        State s = state;
        if (s == State.NONE) {
            windowShown = true;
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen))
            return;
        windowShown = true;
        mc.gui.setScreen(new UpdateScreen(s, mc.gui.screen()));
    }

    private static final class UpdateScreen extends org.figuramc.figura.gui.screens.FiguraConfirmScreen {
        private final State shown;

        UpdateScreen(State shown, net.minecraft.client.gui.screens.Screen parent) {
            super(yes -> {
            }, FiguraText.of("refigura.update.title").withStyle(ChatFormatting.RED),
                    FiguraText.of(shown == State.DOWNLOADED ? "refigura.update.window.downloaded" : "refigura.update.window.available", latest, currentVersion()),
                    parent);
            this.shown = shown;
        }

        @Override
        protected void addButtons(int x, int y) {
            if (shown == State.DOWNLOADED) {
                addRenderableWidget(new org.figuramc.figura.gui.widgets.Button(x - 179, y, 100, 20, FiguraText.of("refigura.update.ok"), null, b -> run(true)));
                addRenderableWidget(new org.figuramc.figura.gui.widgets.Button(x - 75, y, 100, 20, FiguraText.of("refigura.update.changes"), null, b -> openUrl()));
                addRenderableWidget(new org.figuramc.figura.gui.widgets.Button(x + 29, y, 150, 20, FiguraText.of("refigura.update.stop"), null, b -> {
                    stopAutoInstall();
                    run(false);
                }));
            } else {
                addRenderableWidget(new org.figuramc.figura.gui.widgets.Button(x - 130, y, 128, 20, FiguraText.of("refigura.update.download"), null, b -> {
                    openUrl();
                    run(true);
                }));
                addRenderableWidget(new org.figuramc.figura.gui.widgets.Button(x + 2, y, 128, 20, FiguraText.of("refigura.update.later"), null, b -> run(false)));
            }
        }

        private static void openUrl() {
            com.mojang.blaze3d.Blaze3D.openUri(URI.create(releaseUrl));
        }
    }

    /** On joining a world: the line comes a few seconds later, after what the server says on join. */
    public static void onJoin() {
        if (!announced)
            announceTicks = 100;
    }

    public static void tick() {
        showWindow();
        if (announceTicks < 0 || --announceTicks > 0)
            return;
        announceTicks = -1;
        State s = state;
        if (s == State.NONE || announced)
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
}
