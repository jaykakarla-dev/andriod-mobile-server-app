package com.falconova.spark;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Arrays;

/** Exercises real private file copies, hard links and atomic renames with a fake qemu-img. */
public final class RestorePointTest {
    private static int count;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Restore check " + (count + 1));
        count++;
    }
    private static final class Fixture implements DiskGuard.Backend, AutoCloseable {
        final Path root, vm, rollback, first;
        final byte[] initial = new byte[8192], current = new byte[8192];
        int failSync, syncs, failCheck, checks;
        long budget = 10000;
        boolean appear, changeConfig;

        Fixture() throws IOException {
            root = Files.createTempDirectory("spark-point-test-");
            vm = root.resolve("system.qcow2");
            first = root.resolve("restore-0.qcow2");
            rollback = root.resolve(RestorePoint.ROLLBACK);
            ByteBuffer.wrap(initial).putInt(0x514649fb).putInt(3).putLong(24, 16L << 30);
            System.arraycopy(initial, 0, current, 0, initial.length);
            current[2048] = 27;
            Files.write(vm, initial);
        }

        public void syncDirectory() throws IOException {
            if (++syncs == failSync) throw new IOException("Sync failed");
        }
        public int inspect(String name, boolean repair) throws IOException {
            check(!repair);
            if (name.startsWith("restore-copy-")) {
                if (appear) Files.write(vm, current, StandardOpenOption.CREATE_NEW);
                if (changeConfig) Files.write(root.resolve("config"), config(2, 2560, 1));
            }
            return ++checks == failCheck ? 2 : 0;
        }
        public long writableBytes() { return budget; }
        void save() throws IOException { RestorePoint.save(root, this); }
        void restore() throws IOException { RestorePoint.restore(root, this); }
        void removeActive() throws IOException {
            save();
            Files.write(root.resolve("config"), config(2, 2048, 2));
            Files.delete(vm);
            syncs = checks = 0;
        }
        boolean equal(Path p, byte[] expected) throws IOException {
            return Arrays.equals(Files.readAllBytes(p), expected);
        }
        void fail(boolean save) {
            try {
                if (save) save(); else restore();
                throw new AssertionError("Expected failure");
            } catch (IOException expected) { count++; }
        }
        public void close() throws IOException {
            try (DirectoryStream<Path> children = Files.newDirectoryStream(root)) {
                for (Path child : children) Files.delete(child);
            }
            Files.delete(root);
        }
    }
    private static byte[] config(int mode, int ram, int cores) {
        return ByteBuffer.allocate(12).putInt(mode).putInt(ram).putInt(cores).array();
    }
    public static void main(String[] args) throws Exception {
        try (Fixture f = new Fixture()) {
            check(!RestorePoint.exists(f.root));
            check(!RestorePoint.recoveryEvidence(f.root));
            f.fail(false);
            f.save();
            check(RestorePoint.exists(f.root) && !Files.isSameFile(f.first, f.vm));
            Files.write(f.vm, f.current);
            check(f.equal(f.first, f.initial));
            f.restore();
            check(f.equal(f.vm, f.initial) && f.equal(f.rollback, f.current));
            check(RestorePoint.exists(f.root) && !Files.isSameFile(f.first, f.vm));
            f.fail(false);
            check(f.equal(f.vm, f.initial) && f.equal(f.rollback, f.current));
        }
        try (Fixture f = new Fixture()) {
            f.save();
            Files.write(f.vm, f.current);
            f.save();
            check(RestorePoint.exists(f.root));
            Files.write(f.vm, f.initial);
            f.restore();
            check(f.equal(f.vm, f.current) && f.equal(f.rollback, f.initial));
        }
        for (int scenario = 0; scenario < 10; scenario++) {
            try (Fixture f = new Fixture()) {
                f.save();
                Files.write(f.vm, f.current);
                f.syncs = f.checks = 0;
                switch (scenario) {
                    case 0: f.failSync = 1; break; // before index commit
                    case 1: f.budget = 8000; break;
                    case 2: f.failCheck = 1; break;
                    case 3: f.failCheck = 2; break;
                    case 4: f.failSync = 2; break; // replacement rollback
                    case 5: f.failSync = 1; break;
                    case 6: f.failCheck = 2; break;
                    case 7: f.budget = 8000; break;
                    case 8: Files.write(f.first, f.current); break; // same length, incorrect hash
                    case 9: Files.delete(f.vm); break;
                }
                f.fail(scenario < 4);
                if (scenario == 9) check(!Files.exists(f.vm));
                else check(f.equal(f.vm, f.current));
                if (scenario != 8) check(f.equal(f.first, f.initial) && RestorePoint.exists(f.root));
                check(!Files.exists(f.rollback));
            }
        }
        try (Fixture f = new Fixture()) {
            f.save();
            Files.write(f.vm, f.current);
            f.syncs = 0;
            f.failSync = 2;
            f.fail(true);
            check(f.equal(f.first, f.initial) && RestorePoint.exists(f.root));
        }
        for (boolean existingRollback : new boolean[]{true, false}) {
            try (Fixture f = new Fixture()) {
                f.removeActive();
                check(RestorePoint.recoveryEvidence(f.root));
                if (existingRollback) Files.write(f.rollback, f.current);
                f.restore();
                check(f.equal(f.vm, f.initial) && f.equal(f.first, f.initial));
                check(!Files.isSameFile(f.first, f.vm));
                check(f.equal(f.root.resolve("config"), config(2, 2048, 2)));
                check(existingRollback ? f.equal(f.rollback, f.current) : Files.notExists(f.rollback));
                Files.write(f.vm, f.current);
                check(f.equal(f.first, f.initial));
            }
        }
        for (int scenario = 0; scenario < 12; scenario++) {
            try (Fixture f = new Fixture()) {
                f.removeActive();
                Path cfg = f.root.resolve("config");
                switch (scenario) {
                    case 0: f.failSync = 1; break;
                    case 1: f.budget = 8191; break;
                    case 2: f.failCheck = 1; break;
                    case 3: f.failCheck = 2; break;
                    case 4: Files.write(f.first, f.current); break;
                    case 5: Files.write(cfg, new byte[11]); break;
                    case 6: Files.write(cfg, config(0, 2048, 1)); break;
                    case 7: Files.write(cfg, config(3, 1024, 4)); break;
                    case 8: Files.write(cfg, config(1, 1024, 5)); break;
                    case 9: f.appear = true; break;
                    case 10: f.changeConfig = true; break;
                    case 11: Files.createDirectory(f.vm); break;
                }
                f.fail(false);
                if (scenario == 9) check(f.equal(f.vm, f.current));
                else if (scenario == 11) check(Files.isDirectory(f.vm));
                else check(Files.notExists(f.vm, LinkOption.NOFOLLOW_LINKS));
                check(Files.notExists(f.rollback));
                check(f.equal(f.first, scenario == 4 ? f.current : f.initial));
            }
        }
        for (String target : new String[]{"system.qcow2", "config", "system.before-restore.qcow2"}) {
            try (Fixture f = new Fixture()) {
                f.removeActive();
                Path link = f.root.resolve(target);
                if (target.equals("config")) Files.delete(link);
                try {
                    Files.createSymbolicLink(link, f.first);
                } catch (FileSystemException | UnsupportedOperationException unavailable) {
                    System.out.println("Symlink fixture unavailable on this filesystem");
                    break;
                }
                f.fail(false);
                check(Files.isSymbolicLink(link) && f.equal(f.first, f.initial));
            }
        }
        for(String name:new String[]{"restore.point","restore-0.qcow2","restore-1.qcow2",RestorePoint.ROLLBACK,DiskGuard.BACKUP}){
            try(Fixture f=new Fixture()){
                Files.write(f.root.resolve(name),new byte[]{1});
                check(RestorePoint.recoveryEvidence(f.root)&&!RestorePoint.exists(f.root));
            }
        }
        System.out.println("Passed " + count + " restore checks");
    }
}
