package com.falconova.spark;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.PBEKeySpec;

/** Offline, credential-protected, per-install MPIN. No recovery via email. */
final class PinVault {
    private static final int MAGIC = 0x53504e01, ROUNDS = 600_000, MAX_FAILURES = 5;
    private static final long COOLDOWN = 60_000L;
    private static final Object LOCK = new Object();
    private static final String ALIAS = "spark.mpin.hmac.v1";

    interface Platform {
        SecretKey key(boolean create) throws Exception;
        long elapsed();
        long wall();
        int boot();
        void sync() throws Exception;
    }

    PinVault(Context c) {
        this(c.getNoBackupFilesDir(), new Platform() {
            private final Context app = c.getApplicationContext();
            private final int bootCount = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            public int boot() { return bootCount; }
            public long wall() { return System.currentTimeMillis(); }
            public long elapsed() { return SystemClock.elapsedRealtime(); }
            public SecretKey key(boolean create) throws Exception {
                KeyStore store = KeyStore.getInstance("AndroidKeyStore");
                store.load(null);
                if (!create) return (SecretKey) store.getKey(ALIAS, null);
                if (store.containsAlias(ALIAS)) throw invalid();
                KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
                gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build());
                return gen.generateKey();
            }
            public void sync() throws Exception {
                FileDescriptor fd = Os.open(app.getNoBackupFilesDir().getPath(),
                        OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW, 0);
                try { Os.fsync(fd); } finally { Os.close(fd); }
            }
        });
    }

    private static final class State {
        String email = "";
        final byte[] salt = new byte[32];
        byte[] verifier = new byte[32];
        int failures, boot;
        long wall, elapsed;
    }

    private final Platform platform;
    private final Path path;
    private volatile State view;
    private static final State BLOCKED = new State();

    PinVault(File directory, Platform platform) {
        this.platform = platform;
        path = directory.toPath().resolve("mpin.bin");
        // Cache only the authentication state for UI polling. Every actual
        // mutation reloads and authenticates the file under the process lock.
        try { view = read(platform.key(false)); }
        catch (Exception invalidState) { view = BLOCKED; }
    }

    static boolean validEmail(String value) {
        if (value == null || value.length() > 254) return false;
        int at = value.indexOf('@');
        if (at < 1 || at > 64 || at != value.lastIndexOf('@')) return false;
        String local = value.substring(0, at);
        if (!local.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+") ||
                local.startsWith(".") || local.endsWith(".") || local.contains("..")) return false;
        String[] labels = value.substring(at + 1).split("\\.", -1);
        if (labels.length < 2) return false;
        for (String label : labels) {
            if (label.length() > 63 || !label.matches("[A-Za-z0-9-]+") ||
                    label.startsWith("-") || label.endsWith("-")) return false;
        }
        return true;
    }

    static boolean validPin(char[] pin) {
        if (pin == null || pin.length != 6) return false;
        int bad = 0;
        for (char ch : pin) bad |= (ch - '0') | ('9' - ch);
        return bad >= 0;
    }

    boolean enrolled() { return view != null; }
    String email() { State s = view; return s == null ? "" : s.email; }
    long remainingSeconds() { return remaining(view); }

    private long remaining(State s) {
        if (s == null || s.failures < MAX_FAILURES) return 0;
        long age = s.boot >= 0 && s.boot == platform.boot()
                ? platform.elapsed() - s.elapsed : platform.wall() - s.wall;
        return age >= COOLDOWN ? 0 : (COOLDOWN - Math.max(0, age) + 999) / 1000;
    }

    private static GeneralSecurityException invalid() {
        return new GeneralSecurityException("Local MPIN record unavailable");
    }

    // Domain separate the PIN verifier and the authenticated record, including
    // its retry state. The HMAC key never leaves Android Keystore.
    private static byte[] tag(SecretKey key, byte domain, byte[] bytes) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        mac.update(domain);
        return mac.doFinal(bytes);
    }

    private static byte[] verifier(SecretKey key, byte[] salt, char[] pin) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, ROUNDS, 256);
        byte[] derived = null;
        try {
            derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return tag(key, (byte) 1, derived);
        } finally {
            spec.clearPassword();
            if (derived != null) Arrays.fill(derived, (byte) 0);
        }
    }

    private State read(SecretKey key) throws Exception {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS) && key == null) return null;
        if (key == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        long length = Files.size(path);
        if (length < 32 || length > 512) throw invalid();
        byte[] data = new byte[(int) length - 32], signature = new byte[32];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS))) {
            in.readFully(data);
            in.readFully(signature);
            if (in.read() != -1 || !MessageDigest.isEqual(signature, tag(key, (byte) 2, data))) throw invalid();
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != MAGIC || in.readInt() != ROUNDS) throw invalid();
        State s = new State();
        s.email = in.readUTF();
        in.readFully(s.salt);
        in.readFully(s.verifier);
        s.failures = in.readInt();
        s.boot = in.readInt();
        s.wall = in.readLong();
        s.elapsed = in.readLong();
        if (in.read() != -1 || !validEmail(s.email) || s.failures < 0 || s.failures > MAX_FAILURES ||
                s.boot < -1 || s.elapsed < 0 || s.wall < 0) throw invalid();
        return s;
    }

    private void save(SecretKey key, State s) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC);
        out.writeInt(ROUNDS);
        out.writeUTF(s.email);
        out.write(s.salt);
        out.write(s.verifier);
        out.writeInt(s.failures);
        out.writeInt(s.boot);
        out.writeLong(s.wall);
        out.writeLong(s.elapsed);
        byte[] data = bytes.toByteArray();
        byte[] signature = tag(key, (byte) 2, data);
        Path tmp = Files.createTempFile(path.getParent(), "pin-", ".tmp");
        try {
            try (OutputStream stream = Files.newOutputStream(tmp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                stream.write(data);
                stream.write(signature);
            }
            try (FileChannel file = FileChannel.open(tmp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                file.force(true);
            }
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            platform.sync();
            view = s;
        } finally { Files.deleteIfExists(tmp); }
    }

    void enroll(String email, char[] pin) throws Exception {
        try {
            if (!validEmail(email) || !validPin(pin)) throw new IllegalArgumentException("Invalid enrollment");
            synchronized (LOCK) {
                if (enrolled() || read(platform.key(false)) != null) throw invalid();
                view = BLOCKED;
                State s = new State();
                s.email = email;
                new SecureRandom().nextBytes(s.salt);
                SecretKey key = platform.key(true);
                s.verifier = verifier(key, s.salt, pin);
                save(key, s);
            }
        } finally { if (pin != null) Arrays.fill(pin, '\0'); }
    }

    boolean unlock(char[] pin) throws Exception {
        try {
            synchronized (LOCK) {
                SecretKey key = platform.key(false);
                State s = read(key);
                if (s == null) throw invalid();
                if (remaining(s) != 0) { view = s; return false; }
                // Charge the attempt durably before comparison so killing the
                // process mid-verification cannot bypass the retry limit.
                s.failures = s.failures == MAX_FAILURES ? 1 : s.failures + 1;
                s.boot = platform.boot();
                s.elapsed = platform.elapsed();
                s.wall = platform.wall();
                save(key, s);
                if (!validPin(pin)) return false;
                byte[] entered = verifier(key, s.salt, pin);
                try {
                    if (!MessageDigest.isEqual(s.verifier, entered)) return false;
                } finally { Arrays.fill(entered, (byte) 0); }
                State cleared = read(key);
                if (cleared == null) throw invalid();
                cleared.failures = 0;
                save(key, cleared);
                return true;
            }
        } catch (Exception e) {
            view = BLOCKED;
            throw e;
        } finally { if (pin != null) Arrays.fill(pin, '\0'); }
    }
}
