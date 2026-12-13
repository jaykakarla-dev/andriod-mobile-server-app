package com.falconova.spark;

import java.io.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Plain JVM tests. Real PBKDF2, MAC and atomic files, fake Android key and clock. */
public final class PinVaultTest {
    private static int checks;
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("Vault assertion " + (checks + 1));
        checks++;
    }
    private interface Attempt { void run() throws Exception; }
    private static void rejected(Attempt a) {
        try { a.run(); throw new AssertionError("Expected rejection"); }
        catch (Exception expected) { checks++; }
    }
    private static final class Device implements PinVault.Platform {
        SecretKey secret;
        int count = 2;
        long utc = 1_800_000_000_000L, uptime = 1_000_000L;
        boolean syncError;
        public long wall() { return utc; }
        public long elapsed() { return uptime; }
        public int boot() { return count; }
        public void sync() throws IOException { if (syncError) throw new IOException("Simulated storage error"); }
        public SecretKey key(boolean create) throws Exception {
            if (create) {
                require(secret == null);
                secret = KeyGenerator.getInstance("HmacSHA256").generateKey();
            }
            return secret;
        }
    }
    public static void main(String[] args) throws Exception {
        require(!PinVault.validEmail(null));
        for (String s : new String[]{"", "a@", "a@b", "a@-x.test", "a..b@x.test", "a@x..test",
                "x@y@z.test", " a@b.test", "a@b.test\n", "a@b.test."}) require(!PinVault.validEmail(s));
        String address = "test+local@example.test";
        require(PinVault.validEmail(address));
        require(!PinVault.validPin(null));
        require(!PinVault.validPin(new char[5]));
        require(!PinVault.validPin(new char[7]));
        char[] pin = new char[6];
        SecureRandom random = new SecureRandom();
        for (int i=0; i<pin.length; i++) pin[i] = (char) ('0' + random.nextInt(10));
        pin[0] = '0';
        require(PinVault.validPin(pin));
        char[] wrong = pin.clone();
        wrong[0] = '\u0660';
        require(!PinVault.validPin(wrong));
        wrong[0] = '1';
        Path temp = Files.createTempDirectory("spark-vault-test-");
        Path file = temp.resolve("mpin.bin");
        try {
            Device d = new Device();
            PinVault first = new PinVault(temp.toFile(), d);
            PinVault stale = new PinVault(temp.toFile(), d);
            require(!first.enrolled() && first.email().isEmpty() && first.remainingSeconds() == 0);
            rejected(() -> first.enroll("invalid", pin.clone()));
            char[] supplied = pin.clone();
            first.enroll(address, supplied);
            require(Arrays.equals(supplied, new char[6]));
            require(first.enrolled() && first.email().equals(address));
            rejected(() -> first.enroll(address, wrong.clone()));
            rejected(() -> stale.enroll(address, wrong.clone()));
            require(first.unlock(pin.clone()));
            for (int i=1;i<=5;i++) {
                supplied = wrong.clone();
                PinVault v = new PinVault(temp.toFile(), d);
                require(!v.unlock(supplied));
                require(Arrays.equals(supplied, new char[6]));
                require(v.remainingSeconds() == (i==5 ? 60 : 0));
            }
            PinVault retry = new PinVault(temp.toFile(), d);
            require(!retry.unlock(pin.clone()));
            d.utc += 9_000_000L;
            require(retry.remainingSeconds() == 60);
            d.utc -= 9_000_000L;
            d.uptime += 59_999L;
            require(retry.remainingSeconds() == 1);
            d.count++;
            d.uptime = 0;
            d.utc += 25_000L;
            PinVault rebooted = new PinVault(temp.toFile(), d);
            require(rebooted.remainingSeconds() == 35);
            d.utc += 35_000L;
            require(rebooted.unlock(pin.clone()));
            require(!rebooted.unlock(wrong.clone()) && rebooted.remainingSeconds() == 0);
            d.syncError = true;
            rejected(() -> rebooted.unlock(pin.clone()));
            d.syncError = false;
            byte[] original = Files.readAllBytes(file);
            for (int offset : new int[]{0, 10, 32, original.length-33, original.length-1}) {
                byte[] changed = original.clone();
                changed[offset] ^= 1;
                Files.write(file, changed);
                PinVault broken = new PinVault(temp.toFile(), d);
                require(broken.enrolled() && broken.email().isEmpty());
                rejected(() -> broken.unlock(pin.clone()));
                rejected(() -> broken.enroll(address, wrong.clone()));
            }
            Files.write(file, new byte[3]);
            require(new PinVault(temp.toFile(), d).enrolled());
            Files.write(file, original);
            Device other = new Device();
            PinVault absentKey = new PinVault(temp.toFile(), other);
            require(absentKey.enrolled() && absentKey.email().isEmpty());
            rejected(() -> absentKey.unlock(pin.clone()));
            other.key(true);
            rejected(() -> new PinVault(temp.toFile(), other).unlock(pin.clone()));
            Files.delete(file);
            PinVault missingRecord = new PinVault(temp.toFile(), d);
            require(missingRecord.enrolled());
            rejected(() -> missingRecord.enroll(address, pin.clone()));
            System.out.println("Passed " + checks + " vault checks");
        } finally {
            Arrays.fill(pin, '\0');
            Arrays.fill(wrong, '\0');
            Files.deleteIfExists(file);
            Files.delete(temp);
        }
    }
}
