package com.falconova.spark;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/** Caller holds the stopped-guest gate for the entire save or restore. */
final class RestorePoint {
    static final String ROLLBACK = "system.before-restore.qcow2";
    private static final String INDEX = "restore.point";
    private static final int MAGIC = 0x53525001;
    private RestorePoint() {}

    static boolean exists(Host h) {
        return exists(h.root.toPath());
    }

    static boolean missing(Host h) {
        return Files.notExists(h.file("system.qcow2").toPath(), LinkOption.NOFOLLOW_LINKS);
    }

    static boolean recoveryRequired(Host h) {
        return missing(h) && recoveryEvidence(h.root.toPath());
    }

    static boolean recoveryEvidence(Path root) {
        for (String name : new String[]{INDEX, "restore-0.qcow2", "restore-1.qcow2", ROLLBACK, DiskGuard.BACKUP}) {
            if (!Files.notExists(root.resolve(name), LinkOption.NOFOLLOW_LINKS)) return true;
        }
        return false;
    }

    static synchronized void save(Host h) throws IOException {
        save(h.root.toPath(), DiskGuard.backend(h));
    }

    static synchronized void restore(Host h) throws IOException {
        restore(h.root.toPath(), DiskGuard.backend(h));
    }

    private static final class Point {
        final int slot;
        final long capacity, length;
        final byte[] hash;
        Point(int slot, long capacity, long length, byte[] hash) {
            this.slot = slot;
            this.capacity = capacity;
            this.length = length;
            this.hash = hash;
        }
        Path disk(Path root) { return root.resolve("restore-" + slot + ".qcow2"); }
    }

    private static void requireRoot(Path root) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing private machine directory");
    }

    private static Point read(Path root) throws IOException {
        requireRoot(root);
        Path index = root.resolve(INDEX);
        if (!Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("No saved restore point");
        try (DataInputStream in = new DataInputStream(Files.newInputStream(index, LinkOption.NOFOLLOW_LINKS))) {
            if (in.readInt() != MAGIC) throw new IOException("Unrecognized restore point");
            Point p = new Point(in.readInt(), in.readLong(), in.readLong(), new byte[32]);
            in.readFully(p.hash);
            if (in.read() != -1 || (p.slot != 0 && p.slot != 1) || p.length < 72 ||
                    DiskGuard.virtualSize(p.disk(root)) != p.capacity || Files.size(p.disk(root)) != p.length)
                throw new IOException("Invalid restore point");
            return p;
        }
    }

    // Lightweight presence check for the dashboard. Restore hashes the complete file.
    static boolean exists(Path root) {
        try { read(root); return true; }
        catch (IOException e) { return false; }
    }

    private static byte[] digest(Path source, OutputStream copy) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        try (InputStream in = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            byte[] b = new byte[256 * 1024];
            int n;
            while ((n = in.read(b)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Disk copy interrupted");
                sha.update(b, 0, n);
                if (copy != null) copy.write(b, 0, n);
            }
        }
        return sha.digest();
    }

    private static byte[] copy(Path source, Path target, byte[] expected, DiskGuard.Backend backend)
            throws IOException {
        long capacity = DiskGuard.virtualSize(source);
        BasicFileAttributes before = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (backend.writableBytes() < before.size())
            throw new IOException("Not enough space for an independent disk copy and Android reserve");
        if (backend.inspect(source.getFileName().toString(), false) != 0)
            throw new IOException("Source disk needs a consistency check before copying");
        byte[] hash;
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            hash = digest(source, out);
        }
        DiskGuard.syncFile(target);
        BasicFileAttributes after = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!after.isRegularFile() || before.size() != after.size() ||
                !Objects.equals(before.fileKey(), after.fileKey()) ||
                !before.lastModifiedTime().equals(after.lastModifiedTime()) ||
                (expected != null && !MessageDigest.isEqual(expected, hash)) ||
                Files.size(target) != before.size() || DiskGuard.virtualSize(target) != capacity ||
                backend.inspect(target.getFileName().toString(), false) != 0 ||
                !MessageDigest.isEqual(hash, digest(target, null)))
            throw new IOException("Restore point verification failed. Current disk kept.");
        if (backend.writableBytes() < 0) throw new IOException("Device storage reserve reached");
        return hash;
    }

    static void save(Path root, DiskGuard.Backend backend) throws IOException {
        requireRoot(root);
        Path index = root.resolve(INDEX);
        Point previous = Files.exists(index, LinkOption.NOFOLLOW_LINKS) ? read(root) : null;
        Path original = root.resolve("system.qcow2");
        int slot = previous == null ? 0 : 1 - previous.slot;
        Path candidate = root.resolve("restore-" + slot + ".qcow2");
        // Only the inactive, app-owned slot may contain an interrupted save.
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid restore slot");
            Files.delete(candidate);
        }
        Files.createFile(candidate);
        boolean committed = false;
        try {
            byte[] hash = copy(original, candidate, null, backend);
            Path pointer = Files.createTempFile(root, "point-", ".tmp");
            try {
                try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(pointer,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
                    out.writeInt(MAGIC);
                    out.writeInt(slot);
                    out.writeLong(DiskGuard.virtualSize(candidate));
                    out.writeLong(Files.size(candidate));
                    out.write(hash);
                }
                DiskGuard.syncFile(pointer);
                // Persist the new standalone image before committing its pointer.
                backend.syncDirectory();
                Files.move(pointer, index, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                committed = true;
                backend.syncDirectory();
            } finally {
                Files.deleteIfExists(pointer);
            }
            if (previous != null) {
                // Failure to reclaim the inactive slot does not invalidate this save.
                try { Files.delete(previous.disk(root)); } catch (IOException ignored) {}
            }
        } finally {
            if (!committed) Files.deleteIfExists(candidate);
        }
    }

    // Host.config() is exactly three big-endian integers. Recovery must not
    // invent a profile or modify a saved configuration to fit this phone.
    private static int[] recoveryConfig(Path root) throws IOException {
        Path config = root.resolve("config");
        if (!Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing saved server settings");
        try (DataInputStream input = new DataInputStream(Files.newInputStream(config, LinkOption.NOFOLLOW_LINKS))) {
            int mode = input.readInt(), ram = input.readInt(), cores = input.readInt();
            if (input.read() != -1 || mode < 1 || mode > 3 || ram < Host.MIN[mode] ||
                    ram > 8192 || cores < 1 || cores > 4)
                throw new IOException("Invalid saved server settings");
            return new int[]{mode, ram, cores};
        }
    }

    private static void publishMissing(Path original, Path staged, DiskGuard.Backend backend) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Restore interrupted");
        try {
            // The staged inode is independent of the snapshot. link(2) creates
            // the live name atomically and fails if any entry appeared there.
            Files.createLink(original, staged);
        } catch (UnsupportedOperationException e) {
            throw new IOException("Storage cannot safely install the recovered copy", e);
        }
        try {
            backend.syncDirectory();
        } catch (IOException failure) {
            try {
                if (Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(original, staged)) {
                    Files.delete(original);
                    backend.syncDirectory();
                }
            } catch (IOException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }

    static void restore(Path root, DiskGuard.Backend backend) throws IOException {
        Point point = read(root);
        Path original = root.resolve("system.qcow2");
        Path rollback = root.resolve(ROLLBACK);
        boolean missing = Files.notExists(original, LinkOption.NOFOLLOW_LINKS);
        if (!missing && !Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unsafe active disk path");
        if (!Files.notExists(rollback, LinkOption.NOFOLLOW_LINKS)) {
            if (!missing) throw new IOException("A previous rollback disk already exists. Current disk kept.");
            if (!Files.isRegularFile(rollback, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Unsafe rollback disk path");
        }
        int[] saved = missing ? recoveryConfig(root) : null;
        Path staged = Files.createTempFile(root, "restore-copy-", ".qcow2");
        try {
            copy(point.disk(root), staged, point.hash, backend);
            if (missing) {
                if (!java.util.Arrays.equals(saved, recoveryConfig(root)))
                    throw new IOException("Server settings changed during recovery");
                publishMissing(original, staged, backend);
            } else {
                DiskGuard.publish(original, staged, rollback, backend);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }
}
