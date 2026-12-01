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
import java.util.Base64;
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
    private static boolean swapHooked, announced;
    private static int announceTicks = -1;

    private ReFiguraUpdater() {
    }

    /** At client start: the check runs on its own thread, the game does not wait for the network. */
    public static void start() {
        if (Configs.REFIGURA_UPDATES.value == 0 || (FabricLoader.getInstance().isDevelopmentEnvironment() && System.getProperty(TEST_JAR) == null))
            return;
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
                } catch (Exception e) {
                    FiguraMod.debug("ReFigura update check: {} did not answer: {}", api, e.toString());
                }
            }
            if (release == null || !release.has("tag_name"))
                return;
            String tag = release.get("tag_name").getAsString();
            String version = tag.startsWith("v") ? tag.substring(1) : tag;
            if (!version.matches("\\d+(\\.\\d+)*") || compare(version, current) <= 0)
                return;
            latest = version;
            if (release.has("html_url"))
                releaseUrl = release.get("html_url").getAsString();
            state = State.AVAILABLE;
            FiguraMod.LOGGER.info("ReFigura {} is out (this is {})", version, current);

            if (Configs.REFIGURA_UPDATES.value == 2)
                download(http, release, version);
        } catch (Exception e) {
            FiguraMod.LOGGER.warn("ReFigura update check failed", e);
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

    /** At exit: old jar out, new one in. On Windows after this process is gone, the running jar is locked till then. */
    private static void swap() {
        Path pending = pendingJar, target = finalJar, running = runningJar;
        if (pending == null || !Files.isRegularFile(pending) || running == null)
            return;
        try {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                String script = "$ErrorActionPreference='SilentlyContinue'\n"
                        + "Wait-Process -Id " + ProcessHandle.current().pid() + " -Timeout 300\n"
                        + "$old=" + ps(running) + "; $new=" + ps(pending) + "; $dst=" + ps(target) + "\n"
                        + "for ($i = 0; $i -lt 60 -and (Test-Path -LiteralPath $old); $i++) { Remove-Item -LiteralPath $old -Force; if (Test-Path -LiteralPath $old) { Start-Sleep -Milliseconds 500 } }\n"
                        + "if (-not (Test-Path -LiteralPath $old)) { Move-Item -LiteralPath $new -Destination $dst -Force }\n";
                String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
                new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
            } else {
                Files.delete(running);
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            // the pending jar stays, the next launch tries again
            System.err.println("ReFigura update swap failed: " + e);
        }
    }

    private static String ps(Path path) {
        return "'" + path.toString().replace("'", "''") + "'";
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
