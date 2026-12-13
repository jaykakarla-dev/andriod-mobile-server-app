package com.falconova.spark;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;

/** Isolated filesystem fixtures. No emulator, installed VM, or native tools. */
public final class DiskGuardTest {
    private static int count;
    private static void require(boolean accepted) {
        if (!accepted) throw new AssertionError("Check " + (count + 1) + " failed");
        count++;
    }

    private static final class Fixture implements DiskGuard.Backend, AutoCloseable {
        final Path root, disk, backup, temp;
        final byte[] original = new byte[4096];
        final List<String> commands = new ArrayList<>();
        int pre = 3, repair = 0, recheck = 0, failSync, syncs;
        boolean changedSize, lostSpace, repaired;
        long available = 8192;

        Fixture() throws IOException {
            root = Files.createTempDirectory("spark-disk-test-");
            disk = root.resolve("system.qcow2");
            backup = root.resolve(DiskGuard.BACKUP);
            temp = root.resolve("system.qcow2.repair.tmp");
            ByteBuffer.wrap(original).putInt(0x514649fb).putInt(3).putLong(24, 8L << 30);
            Files.write(disk, original, StandardOpenOption.CREATE_NEW);
        }
        public long writableBytes() { return lostSpace && repaired ? -1 : available; }
        public void syncDirectory() throws IOException {
            if (++syncs == failSync) throw new IOException("Simulated sync failure");
        }
        public int inspect(String name, boolean fix) throws IOException {
            commands.add((fix ? "fix " : "check ") + name);
            if (name.equals("system.qcow2")) {
                require(!fix);
                return pre;
            }
            require(name.equals(temp.getFileName().toString()));
            require(!Files.isSameFile(disk, temp));
            if (!fix) return repaired ? recheck : pre;
            require(Arrays.equals(Files.readAllBytes(temp), original));
            try (RandomAccessFile file = new RandomAccessFile(temp.toFile(), "rw")) {
                file.seek(changedSize ? 24 : 256);
                file.writeLong(123);
            }
            repaired = true;
            return repair;
        }
        boolean run(boolean approved) throws IOException {
            return DiskGuard.inspectDisk(root, approved, this);
        }
        void failure(boolean approved, boolean needsPrompt) throws IOException {
            try { run(approved); throw new AssertionError("Unexpected acceptance"); }
            catch (IOException expected) {
                require((expected instanceof DiskGuard.RepairNeeded) == needsPrompt);
            }
            require(Arrays.equals(Files.readAllBytes(disk), original));
        }
        public void close() throws IOException {
            for (Path path : new Path[]{temp, backup, disk, root}) Files.deleteIfExists(path);
        }
    }

    public static void main(String[] args) throws Exception {
        try (Fixture f = new Fixture()) {
            f.pre = 0;
            require(!f.run(true) && f.commands.size() == 1 && !f.repaired);
        }
        try (Fixture f = new Fixture()) {
            f.failure(false, true);
            require(f.commands.size() == 1 && !Files.exists(f.temp) && !Files.exists(f.backup));
        }
        for (int status : new int[]{1, 2, 63, 137}) {
            try (Fixture f = new Fixture()) {
                f.pre = status;
                f.failure(true, false);
                require(!f.repaired);
            }
        }
        for (int failure = 0; failure < 7; failure++) {
            try (Fixture f = new Fixture()) {
                switch (failure) {
                    case 0: f.available = 4095; break;
                    case 1: f.repair = 3; break;
                    case 2: f.recheck = 2; break;
                    case 3: f.changedSize = true; break;
                    case 4: f.failSync = 1; break;
                    case 5: f.failSync = 2; break;
                    case 6: f.lostSpace = true; break;
                    default: throw new AssertionError();
                }
                f.failure(true, false);
                require(!Files.exists(f.temp) && !Files.exists(f.backup));
                if (failure != 0) require(f.repaired);
            }
        }
        for (boolean priorBackup : new boolean[]{true, false}) {
            try (Fixture f = new Fixture()) {
                Path collision = priorBackup ? f.backup : f.temp;
                Files.write(collision, new byte[]{42});
                f.failure(true, false);
                require(Arrays.equals(Files.readAllBytes(collision), new byte[]{42}));
                require(!f.repaired);
            }
        }
        try (Fixture f = new Fixture()) {
            require(f.run(true));
            require(f.syncs == 2 && f.commands.size() == 4);
            require(Arrays.equals(Files.readAllBytes(f.backup), f.original));
            require(!Arrays.equals(Files.readAllBytes(f.disk), f.original));
            require(!Files.isSameFile(f.backup, f.disk) && !Files.exists(f.temp));
        }
        System.out.println("Passed " + count + " disk checks");
    }
}
