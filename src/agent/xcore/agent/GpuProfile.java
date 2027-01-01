package xcore.agent;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.*;
import java.util.zip.CRC32;

/** One bounded local profile per device and CPU configuration. Optional even when the GPU is on. */
final class GpuProfile implements AutoCloseable {
    static final int VERSION = 1; // bump when the format, kernels or band semantics change
    private static final int MAX_BYTES = 64 * 1024;
    private static final String STATUS = "xcore.gpu.profile";
    private final Path file;
    private final String key;
    private byte[] previous;
    private ScheduledExecutorService writer;
    private boolean closed, warned;

    GpuProfile(Path directory, String key) {
        this.key = key;
        file = directory.resolve("routing-" + key + ".bin");
    }

    static String key(byte[] device, int processors, int combat, int campaign) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(device);
        String config = VERSION + "|" + System.getProperty("os.name") + "|" + System.getProperty("os.arch")
                + "|" + System.getenv("PROCESSOR_IDENTIFIER") + "|" + Runtime.version().feature()
                + "|" + Runtime.getRuntime().availableProcessors() + "|" + processors + "|" + combat + "|" + campaign;
        return HexFormat.of().formatHex(digest.digest(config.getBytes(StandardCharsets.UTF_8)));
    }

    static Path legacyDirectory() throws Exception {
        // Resolve from the loaded agent, independent of the launcher's working directory.
        Path jar = Path.of(GpuProfile.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path agent = jar.getParent();
        if (!Files.isRegularFile(jar) || !agent.getFileName().toString().equals("agent"))
            throw new IOException("unexpected agent layout");
        Path directory = agent.getParent().resolve("profiles");
        if (Files.isSymbolicLink(directory)) throw new IOException("profile directory is a link");
        return directory;
    }

    static Path directory() throws Exception {
        // AFAP fingerprints files in mods. Updating a routing profile there
        // invalidates the entire startup snapshot on the next launch.
        String saves = System.getProperty("com.fs.starfarer.settings.paths.saves");
        if (saves == null || saves.isBlank()) return legacyDirectory();
        Path folder = Path.of(saves).toAbsolutePath().normalize().resolve("common").resolve("xCORE");
        if (Files.isSymbolicLink(folder)) throw new IOException("profile directory is a link");
        return folder;
    }

    private static void status(String text) {
        System.setProperty(STATUS, text);
        System.out.println("XCORE routing profile " + text);
    }

    static GpuProfile open(GpuDriver driver) {
        try {
            String id = key(driver.profileDevice(), Agent.processors, AiPass.fixed, CampaignWork.limit());
            GpuProfile profile = new GpuProfile(directory(), id);
            profile.load(legacyDirectory());
            profile.writer = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon()
                    .inheritInheritableThreadLocals(false).name("xCORE-profile").unstarted(r));
            profile.writer.scheduleWithFixedDelay(profile::checkpoint, 30, 30, TimeUnit.SECONDS);
            return profile;
        } catch (Throwable unavailable) {
            // GPU identity and local storage are never prerequisites for numerical work.
            status("session only (" + unavailable.getClass().getSimpleName() + ")");
            return null;
        }
    }

    private byte[] snapshot() throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        out.writeUTF(key);
        GpuRouter.snapshot(out);
        return bytes.toByteArray();
    }

    private static int checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int)crc.getValue();
    }

    int load() throws IOException {
        return load(null);
    }

    int load(Path legacy) throws IOException {
        int loaded = 0;
        Path source = file;
        if (legacy != null && Files.notExists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(legacy))
            source = legacy.resolve(file.getFileName());
        try (InputStream input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length < 8 || bytes.length > MAX_BYTES) throw new IOException("invalid length");
            byte[] body = Arrays.copyOf(bytes, bytes.length - Integer.BYTES);
            var trailer = new DataInputStream(new ByteArrayInputStream(bytes, body.length, Integer.BYTES));
            if (checksum(body) != trailer.readInt()) throw new IOException("invalid checksum");
            var in = new DataInputStream(new ByteArrayInputStream(body));
            if (in.readInt() != VERSION || !key.equals(in.readUTF())) throw new IOException("profile mismatch");
            loaded = GpuRouter.restore(in);
            status("restored " + loaded + " size bands");
        } catch (NoSuchFileException firstRun) {
            status("new");
        } catch (IOException | SecurityException invalid) {
            status("ignored unreadable or incompatible profile");
        }
        previous = loaded > 0 && !source.equals(file) ? null : snapshot();
        return loaded;
    }

    synchronized void checkpoint() {
        if (closed) return;
        try {
            byte[] body = snapshot();
            if (Arrays.equals(previous, body)) return;
            Path directory = file.getParent();
            if (Files.isSymbolicLink(directory)) throw new IOException("profile directory is a link");
            if (!Files.isDirectory(directory)) Files.createDirectories(directory);
            Path temp = Files.createTempFile(file.getParent(), "routing-", ".tmp");
            try {
                try (var out = new DataOutputStream(Files.newOutputStream(temp))) {
                    out.write(body);
                    out.writeInt(checksum(body));
                }
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                previous = body;
                if (warned) status("saving resumed");
                warned = false;
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException | SecurityException failure) {
            if (!warned) status("could not save (" + failure.getClass().getSimpleName() + "), will retry");
            warned = true;
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        if (writer != null) writer.shutdown();
        checkpoint();
        closed = true;
    }
}
