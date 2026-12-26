package com.rs.login;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import minifs.MiniFS;

/** Dedicated account and world stores; never clone or open a developer/Admin store. */
public final class PrivateBetaStores {
    private static final String ACCOUNTS = "accounts_private_beta";
    private static final String WORLD = "world_private_beta_1";
    private static final List<String> DATA_FILES = Arrays.asList(ACCOUNTS + ".data", WORLD + ".data");
    private static final String MANIFEST = "private-beta-sha256.txt";
    private static final String LOCK = ".private-beta.lock";
    private static final String STOP = ".private-beta-stop";
    private static Path root;
    // Kept for the whole process lifetime, including the embedded login core.
    private static Lease lifetimeLease;

    private PrivateBetaStores() {}

    public static synchronized void initialize() {
        if (!PrivateBetaConfig.enabled())
            return;
        if (lifetimeLease != null)
            return;
        Lease lease = null;
        try {
            Path dir = existingDirectory(System.getProperty("slopscape.beta.stores", ""));
            lease = acquire(dir);
            if (Files.exists(dir.resolve(STOP), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Stale private beta stop request; verify server is stopped before clearing it");
            boolean accounts = Files.exists(dir.resolve(DATA_FILES.get(0)), LinkOption.NOFOLLOW_LINKS);
            boolean world = Files.exists(dir.resolve(DATA_FILES.get(1)), LinkOption.NOFOLLOW_LINKS);
            boolean create = Boolean.getBoolean("slopscape.beta.createStores");
            if (accounts != world || accounts == create)
                throw new IOException("Both stores must exist for normal boot, or both be absent for explicit first boot");
            if (create) {
                try (MiniFS a = MiniFS.create(dir.resolve(ACCOUNTS).toString());
                     MiniFS w = MiniFS.create(dir.resolve(WORLD).toString())) {
                    if (!a.flush() || !w.flush())
                        throw new IOException("Fresh private beta stores could not be flushed");
                }
            }
            requirePair(dir);
            root = dir;
            lifetimeLease = lease;
            lease = null;
            System.out.println("PRIVATE_BETA_STORES_READY fresh=" + create);
        } catch (Throwable e) {
            throw new IllegalStateException("Private beta store initialization failed; no developer-data fallback", e);
        } finally {
            if (lease != null) {
                try { lease.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static Path existingDirectory(String value) throws IOException {
        if (value == null || value.isEmpty())
            throw new IOException("Explicit absolute store path required");
        Path dir = Paths.get(value);
        if (!dir.isAbsolute() || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Explicit existing absolute directory required");
        return dir.toRealPath();
    }

    private static void requirePair(Path dir) throws IOException {
        for (String file : DATA_FILES) {
            if (!Files.isRegularFile(dir.resolve(file), LinkOption.NOFOLLOW_LINKS)
                    || Files.size(dir.resolve(file)) <= 0)
                throw new IOException("Private beta requires an intact pair of regular store files");
        }
    }

    private static Path current() {
        if (root == null || lifetimeLease == null)
            throw new IllegalStateException("Private beta stores not initialized");
        return root;
    }

    public static MiniFS openAccounts() throws Throwable {
        Path dir = current();
        requirePair(dir);
        return MiniFS.open(dir.resolve(ACCOUNTS).toString());
    }

    public static MiniFS openWorld() throws Throwable {
        Path dir = current();
        requirePair(dir);
        return MiniFS.open(dir.resolve(WORLD).toString());
    }

    private static final class Lease implements AutoCloseable {
        final FileChannel channel;
        final FileLock lock;

        Lease(FileChannel channel, FileLock lock) {
            this.channel = channel;
            this.lock = lock;
        }

        @Override public void close() throws IOException {
            try { lock.release(); } finally { channel.close(); }
        }
    }

    private static Lease acquire(Path dir) throws IOException {
        Path lockPath = dir.resolve(LOCK);
        if (Files.exists(lockPath, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(lockPath, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid private beta lock file");
        FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null)
                throw new IOException("Private beta stores in use; shut down the owning server first");
            return new Lease(channel, lock);
        } catch (IOException | OverlappingFileLockException e) {
            channel.close();
            throw new IOException("Private beta stores are in use or could not be locked", e);
        }
    }

    private static String digest(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(file, StandardOpenOption.READ)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = stream.read(buf)) != -1)
                digest.update(buf, 0, n);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) {
            int v = b & 255;
            if (v < 16) hex.append('0');
            hex.append(Integer.toHexString(v));
        }
        return hex.toString();
    }

    private static List<String> manifest(Path dir) throws Exception {
        requirePair(dir);
        return Arrays.asList(DATA_FILES.get(0) + "=" + digest(dir.resolve(DATA_FILES.get(0))),
                DATA_FILES.get(1) + "=" + digest(dir.resolve(DATA_FILES.get(1))));
    }

    private static Path makeDestination(String value) throws IOException {
        Path dir = Paths.get(value);
        if (!dir.isAbsolute())
            throw new IOException("Destination must be absolute");
        // Exclusive: never overwrite an existing backup or live store.
        return Files.createDirectory(dir).toRealPath();
    }

    private static void transfer(Path source, Path dest, List<String> expected) throws Exception {
        // Only the two beta stores, never caches, developer data or invite files.
        for (String filename : DATA_FILES) {
            Path output = dest.resolve(filename);
            Files.copy(source.resolve(filename), output);
            try (FileChannel channel = FileChannel.open(output, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
        }
        if (!expected.equals(manifest(dest)))
            throw new IOException("Private beta store copy failed checksum verification");
    }

    /** Polled by the existing game shutdown loop; no remote/admin listener. */
    public static boolean consumeStopRequest() {
        Path stop = current().resolve(STOP);
        try {
            return Files.isRegularFile(stop, LinkOption.NOFOLLOW_LINKS) && Files.size(stop) == 0
                    && Files.deleteIfExists(stop);
        } catch (IOException e) {
            return false;
        }
    }

    private static void requestStop(Path dir) throws IOException {
        requirePair(dir);
        Path lockFile = dir.resolve(LOCK);
        if (!Files.isRegularFile(lockFile, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Private beta server lock missing");
        // Probe the exact lock; a stopped server must not receive a stale marker.
        boolean running;
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            FileLock lock = channel.tryLock();
            running = lock == null;
            if (lock != null)
                lock.release();
        }
        if (!running)
            throw new IOException("Private beta server is not running");
        Files.createFile(dir.resolve(STOP));
        System.out.println("PRIVATE_BETA_GRACEFUL_STOP_REQUESTED");
    }

    /** Offline operator CLI. Backups contain private account data; never distribute. */
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("request-stop")) {
            requestStop(existingDirectory(args[1]));
            return;
        }
        if (args.length != 3 || !(args[0].equals("snapshot") || args[0].equals("restore")))
            throw new IllegalArgumentException("Usage: snapshot|restore <absolute source directory> <new absolute destination directory>");
        Path source = existingDirectory(args[1]);
        try (Lease lease = acquire(source)) {
            List<String> expected = manifest(source);
            if (args[0].equals("restore")) {
                Path manifest = source.resolve(MANIFEST);
                if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS) || Files.size(manifest) > 1024
                        || !Files.readAllLines(manifest, StandardCharsets.US_ASCII).equals(expected))
                    throw new IOException("Backup manifest missing or changed; restore refused");
            }
            Path destination = makeDestination(args[2]);
            // Hold destination lock to prevent a concurrent server opening an incomplete pair.
            try (Lease destinationLease = acquire(destination)) {
                transfer(source, destination, expected);
                if (args[0].equals("snapshot"))
                    Files.write(destination.resolve(MANIFEST), expected, StandardCharsets.US_ASCII,
                            StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            }
            System.out.println("PRIVATE_BETA_" + args[0].toUpperCase(java.util.Locale.ROOT) + "_VERIFIED pairedFiles=2");
        }
    }
}
