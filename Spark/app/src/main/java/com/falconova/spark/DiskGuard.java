package com.falconova.spark;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Run on the engine worker with the guest stopped, before opening the disk. */
final class DiskGuard {
    static final String BACKUP = "system.before-repair.qcow2";
    private static final String SYSTEM = "system.qcow2";
    private static final int LEAKS_ONLY = 3;
    private DiskGuard() {}

    static final class RepairNeeded extends IOException {
        RepairNeeded() {
            super("Leaked disk clusters detected. Approve repair on a copy to keep the original.");
        }
    }

    interface Backend {
        long writableBytes();
        int inspect(String name, boolean repair) throws IOException;
        void syncDirectory() throws IOException;
    }

    static synchronized boolean check(Host h, boolean allowRepair) throws IOException {
        return inspectDisk(h.root.toPath(), allowRepair, backend(h));
    }

    static Backend backend(Host h) {
        return new Backend() {
            public long writableBytes() {
                h.refresh();
                // A restore point is already provisioned even when the active
                // disk is missing. Reserve Android + swap, not a second new VM.
                int headroom = Host.Policy.storageReserve(1, h.capacity, h.swapGiB, true);
                return h.free - (headroom + h.swapGiB) * Host.GB - 64L * Host.MB;
            }
            public int inspect(String name, boolean repair) throws IOException {
                if (repair && !name.equals(SYSTEM + ".repair.tmp")) {
                    throw new IOException("Refusing an in-place repair");
                }
                List<String> args = new ArrayList<>(Arrays.asList("check", "-q", "-f", "qcow2"));
                if (repair) Collections.addAll(args, "-r", "leaks");
                args.add(name);
                Process child = h.start("img", args);
                // qemu-img can report many inconsistencies even in quiet mode.
                Thread drain = new Thread(() -> {
                    try (InputStream stream = child.getInputStream()) {
                        byte[] buf = new byte[4096];
                        while (stream.read(buf) != -1) { /* bounded memory */ }
                    } catch (IOException ignored) {}
                }, "SparkDiskCheck");
                drain.setDaemon(true);
                drain.start();
                try {
                    if (!child.waitFor(180, TimeUnit.SECONDS)) throw new IOException("Disk check timed out");
                    return child.exitValue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Disk check interrupted");
                } finally {
                    if (child.isAlive()) child.destroyForcibly();
                }
            }
            public void syncDirectory() throws IOException {
                try {
                    FileDescriptor fd = Os.open(h.root.getPath(),
                            OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW, 0);
                    try {
                        if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw new IOException("Not a directory");
                        Os.fsync(fd);
                    } finally { Os.close(fd); }
                } catch (ErrnoException e) {
                    throw new IOException("Could not sync private disk directory", e);
                }
            }
        };
    }

    static long virtualSize(Path disk) throws IOException {
        if (!Files.isRegularFile(disk, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing private disk");
        try (RandomAccessFile in = new RandomAccessFile(disk.toFile(), "r")) {
            if (in.readInt() != 0x514649fb) throw new IOException("Unknown disk format");
            int version = in.readInt();
            if ((version != 2 && version != 3) || in.length() < (version == 2 ? 72 : 104))
                throw new IOException("Unsupported disk header");
            if (in.readLong() != 0 || in.readInt() != 0) throw new IOException("External backing file refused");
            in.seek(24);
            long size = in.readLong();
            if (size <= 0) throw new IOException("Invalid disk capacity");
            if (version == 3) {
                in.seek(72);
                if ((in.readLong() & 4) != 0) throw new IOException("External disk data refused");
            }
            return size;
        }
    }

    static void syncFile(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            channel.force(true);
        }
    }

    static boolean inspectDisk(Path root, boolean approved, Backend backend) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid machine directory");
        Path original = root.resolve(SYSTEM);
        Path backup = root.resolve(BACKUP);
        Path staged = root.resolve(SYSTEM + ".repair.tmp");
        long capacity = virtualSize(original);
        int status = backend.inspect(SYSTEM, false);
        if (status == 0) return false;
        if (status != LEAKS_ONLY) throw new IOException("Disk check failed (" + status + "). Original kept.");
        if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS) || Files.exists(staged, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Prior disk backup or repair copy exists. Original kept.");
        BasicFileAttributes before = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (backend.writableBytes() < before.size()) throw new IOException("Not enough free space for a safe repair copy");
        if (!approved) throw new RepairNeeded();

        // Only clean up the staging file if this call created it exclusively.
        Files.createFile(staged);
        try {
            try (InputStream in = Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS);
                 OutputStream out = Files.newOutputStream(staged, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Disk copy interrupted");
                    out.write(buf, 0, n);
                }
            }
            String temp = staged.getFileName().toString();
            if (Files.size(staged) != before.size() || virtualSize(staged) != capacity ||
                    backend.inspect(temp, false) != LEAKS_ONLY)
                throw new IOException("Disk copy verification failed");
            if (backend.inspect(temp, true) != 0 || backend.inspect(temp, false) != 0 ||
                    virtualSize(staged) != capacity)
                throw new IOException("Copy failed the repair check. Original kept.");
            if (backend.writableBytes() < 0) throw new IOException("Device storage reserve reached");
            syncFile(staged);
            BasicFileAttributes after = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!after.isRegularFile() || before.size() != after.size() ||
                    !before.lastModifiedTime().equals(after.lastModifiedTime()) ||
                    !Objects.equals(before.fileKey(), after.fileKey()) || virtualSize(original) != capacity)
                throw new IOException("Original disk changed during repair");
            publish(original, staged, backup, backend);
            return true;
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    static void publish(Path original, Path staged, Path backup, Backend backend) throws IOException {
        boolean published = false, linked = false;
        try {
            if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Missing private disk");
            // link(2) is exclusive and retains the old inode throughout rename.
            // Never emulate this with a delete or a pair of non-atomic renames.
            Files.createLink(backup, original);
            linked = true;
            syncFile(backup);
            backend.syncDirectory();
            if (!Files.isSameFile(backup, original) || Thread.currentThread().isInterrupted())
                throw new IOException("Backup verification interrupted");
            Files.move(staged, original, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            published = true;
            try {
                backend.syncDirectory();
            } catch (IOException failure) {
                // The original is already durable at BACKUP. Restore it to the
                // normal location if the filesystem cannot commit publication.
                try {
                    Files.move(backup, original, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    backend.syncDirectory();
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        } catch (UnsupportedOperationException e) {
            throw new IOException("Storage cannot safely preserve a disk backup", e);
        } finally {
            if (!published) {
                // An interrupted pre-commit must not leave a second live name
                // for the original. Never remove an unrelated backup.
                if (linked && Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)
                        && Files.isSameFile(original, backup)) Files.delete(backup);
            }
        }
    }
}
