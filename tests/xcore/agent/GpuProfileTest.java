package xcore.agent;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

/** Exercise file compatibility and routing across restarts without a GPU requirement. */
public final class GpuProfileTest {
    private static void train(GpuRouter.Band band, long cpu, long gpu) {
        for (int i = 0; i < GpuRouter.Band.SAMPLES; i++) {
            assert !band.next().gpu();
            band.record(false, cpu);
            assert band.next().gpu();
            band.record(true, gpu);
        }
    }

    static byte[] state() throws IOException {
        var bytes = new ByteArrayOutputStream();
        GpuRouter.snapshot(new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    private static void restore(byte[] bytes) throws IOException {
        GpuRouter.restore(new DataInputStream(new ByteArrayInputStream(bytes)));
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of(args[0]), "profile-test-");
        String key = GpuProfile.key(new byte[]{1}, 12, 12, 12);
        String other = GpuProfile.key(new byte[]{2}, 12, 12, 12);
        assert !key.equals(other);
        assert !key.equals(GpuProfile.key(new byte[]{1}, 12, 12, 4));
        assert !key.equals(GpuProfile.key(new byte[]{1}, 12, 4, 12));
        Path dir = root.resolve("profiles"), file = dir.resolve("routing-" + key + ".bin");
        byte[] empty = state();
        try (var first = new GpuProfile(dir, key)) {
            assert first.load() == 0;
            first.checkpoint();
            assert !Files.exists(dir);
            train(GpuRouter.SQUARED.band(400), 20_000, 100_000);
            train(GpuRouter.DISTANCE.band(400), 100_000, 20_000);
            GpuRouter.SQUARED.band(257).record(false, 25_000);
            GpuRouter.TRADE.band(512).miss();
            for (int i=0; i<250; i++) assert GpuRouter.DISTANCE.band(400).next().gpu();
            first.checkpoint();
            assert Files.isRegularFile(file);
            GpuRouter.DISTANCE.band(1382).record(false, 13_000);
        }
        byte[] saved = state();
        String property = "com.fs.starfarer.settings.paths.saves";
        String original = System.getProperty(property);
        try {
            Path saves = root.resolve("saves");
            System.setProperty(property, saves.toString());
            Path target = GpuProfile.directory();
            assert target.equals(saves.toAbsolutePath().resolve("common").resolve("xCORE"));
            byte[] legacy = Files.readAllBytes(file);
            restore(empty);
            try (var moved = new GpuProfile(target, key)) {
                assert moved.load(dir) == 5;
                assert Arrays.equals(saved, state());
            }
            assert Arrays.equals(legacy, Files.readAllBytes(file));
            assert Files.isRegularFile(target.resolve(file.getFileName()));
            restore(empty);
            try (var reopened = new GpuProfile(target, key)) {
                assert reopened.load(root.resolve("missing")) == 5;
                assert Arrays.equals(saved, state());
            }
        } finally {
            if (original == null) System.clearProperty(property);
            else System.setProperty(property, original);
        }
        restore(empty);
        try (var second = new GpuProfile(dir, key)) {
            assert second.load() == 5;
            assert Arrays.equals(saved, state());
            assert GpuRouter.SQUARED.band(400).next() == GpuRouter.CPU;
            assert GpuRouter.TRADE.band(512).next() == GpuRouter.CPU;
            assert GpuRouter.SQUARED.band(257).next().gpu();
            assert GpuRouter.DISTANCE.band(1382).next().gpu();
            var b = GpuRouter.DISTANCE.band(400);
            for (int i=0; i<6; i++) assert b.next().gpu();
            train(b, 12_000, 50_000);
            assert b.next() == GpuRouter.CPU;
        }
        restore(empty);
        assert new GpuProfile(dir, key).load() == 5;
        assert GpuRouter.DISTANCE.band(400).next() == GpuRouter.CPU;
        restore(empty);
        Files.copy(file, dir.resolve("routing-" + other + ".bin"));
        assert new GpuProfile(dir, other).load() == 0;
        byte[] broken = Files.readAllBytes(file);
        broken[broken.length/2] ^= 1;
        Files.write(file, broken);
        assert new GpuProfile(dir, key).load() == 0;
        Files.write(file, new byte[65537]);
        assert new GpuProfile(dir, key).load() == 0;
        try {
            restore(Arrays.copyOf(saved, saved.length - 1));
            throw new AssertionError("truncated profile installed");
        } catch (EOFException expected) { }
        assert Arrays.equals(empty, state());
        // A regular file in place of the directory must not disable routing or overwrite the file.
        try (var blocked = new GpuProfile(file, key)) {
            assert blocked.load() == 0;
            train(GpuRouter.SQUARED.band(400), 100_000, 20_000);
            blocked.checkpoint();
            assert GpuRouter.SQUARED.band(400).next().gpu();
            assert Files.size(file) == 65537;
        }
        System.out.println("GpuProfileTest passed");
    }
}
