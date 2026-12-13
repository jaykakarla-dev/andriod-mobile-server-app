package com.falconova.spark;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserManager;
import android.util.AtomicFile;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Recovery of an already approved local guest. Never provisions a new machine. */
public final class Resume extends BroadcastReceiver {
    static final String ACTION = BuildConfig.APPLICATION_ID + ".RESUME";
    private static final int FORMAT = 0x53504b01;
    private static final long WINDOW_MS = 30 * 60_000L;
    private static final int MAX_ATTEMPTS = 3;

    private static final class State {
        int mode, ram, cpu, swap, attempts;
        boolean ready;
        long requestedAt, window;
    }

    private static AtomicFile file(Context c, String name) {
        return new AtomicFile(new File(c.getNoBackupFilesDir(), name));
    }

    private static boolean unlocked(Context c) {
        UserManager users = c.getSystemService(UserManager.class);
        return users != null && users.isUserUnlocked();
    }

    private static boolean valid(State state) {
        return state.mode >= 1 && state.mode <= 3 && state.ram >= Host.MIN[state.mode]
                && state.cpu >= 1 && state.cpu <= 4
                && (state.swap == 0 || state.swap == 2 || state.swap == 4 || state.swap == 8)
                && state.attempts >= 0 && state.attempts <= MAX_ATTEMPTS;
    }

    private static State read(Context c) {
        if (!unlocked(c)) return null;
        try (DataInputStream in = new DataInputStream(file(c, "resume.bin").openRead())) {
            if (in.readInt() != FORMAT || in.readInt() != BuildConfig.VERSION_CODE) return null;
            State s = new State();
            s.mode = in.readInt();
            s.ram = in.readInt();
            s.cpu = in.readInt();
            s.swap = in.readInt();
            s.ready = in.readBoolean();
            s.attempts = in.readInt();
            s.requestedAt = in.readLong();
            s.window = in.readLong();
            return valid(s) && in.read() == -1 ? s : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean save(Context c, State s) {
        AtomicFile f = file(c, "resume.bin");
        FileOutputStream raw = null;
        try {
            raw = f.startWrite();
            DataOutputStream out = new DataOutputStream(raw);
            out.writeInt(FORMAT);
            out.writeInt(BuildConfig.VERSION_CODE);
            out.writeInt(s.mode);
            out.writeInt(s.ram);
            out.writeInt(s.cpu);
            out.writeInt(s.swap);
            out.writeBoolean(s.ready);
            out.writeInt(s.attempts);
            out.writeLong(s.requestedAt);
            out.writeLong(s.window);
            out.flush();
            f.finishWrite(raw);
            return true;
        } catch (IOException e) {
            if (raw != null) f.failWrite(raw);
            f.delete();
            return false;
        }
    }

    // Only a manual, confirmed start can replace a stopped/failed session.
    static synchronized void request(Context c, int mode, int ram, int cpus, int swap) {
        if (mode == 0 || !unlocked(c)) return;
        clear(c);
        State s = new State();
        s.mode = mode;
        s.ram = ram;
        s.cpu = cpus;
        s.swap = swap;
        s.requestedAt = System.currentTimeMillis();
        if (valid(s)) save(c, s);
    }

    private static boolean matches(Host h, State s) {
        int[] cfg = h.config();
        return cfg != null && cfg[0] == s.mode && cfg[1] == s.ram && cfg[2] == s.cpu
                && h.file("system.qcow2").isFile() && h.diskGiB(s.mode) > 0;
    }

    static synchronized void initialized(Context c) {
        State s = read(c);
        if (s == null || s.ready || !matches(new Host(c), s)) return;
        s.ready = true;
        save(c, s);
    }

    static synchronized boolean enabled(Context c) {
        State s = read(c);
        return s != null && s.ready;
    }

    static synchronized void clear(Context c) {
        file(c, "resume.bin").delete();
    }

    // Android's active-apps Stop button can terminate us without a callback.
    private static boolean userStopped(Context c, long requestedAt) {
        if (Build.VERSION.SDK_INT < 30) return false;
        ActivityManager am = c.getSystemService(ActivityManager.class);
        if (am == null) return true;
        for (ApplicationExitInfo exit : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 8)) {
            if (c.getPackageName().equals(exit.getProcessName()) && exit.getTimestamp() >= requestedAt
                    && exit.getReason() == ApplicationExitInfo.REASON_USER_REQUESTED) return true;
        }
        return false;
    }

    // Both sticky recreation and the post-unlock receiver use this gate.
    static synchronized Intent restore(Context c) {
        State s = read(c);
        if (s == null || !s.ready) return null;
        Host h = new Host(c);
        h.swapGiB = s.swap;
        try {
            if (!h.signed() || !matches(h, s) || userStopped(c, s.requestedAt)
                    || h.problem(s.mode, s.ram, s.cpu) != null) {
                clear(c);
                return null;
            }
        } catch (RuntimeException e) {
            clear(c);
            return null;
        }
        long now = System.currentTimeMillis();
        if (s.window == 0 || now - s.window >= WINDOW_MS) {
            s.window = now;
            s.attempts = 0;
        }
        if (s.attempts >= MAX_ATTEMPTS) {
            clear(c);
            return null;
        }
        // Commit before launch. Becoming healthy briefly does not reset the budget.
        s.attempts++;
        if (!save(c, s)) return null;
        return new Intent(c, Engine.class).setAction(ACTION)
                .putExtra("mode", s.mode).putExtra("ram", s.ram)
                .putExtra("cpu", s.cpu).putExtra("swap", s.swap);
    }

    @Override public void onReceive(Context c, Intent i) {
        if (i == null || !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()) || !unlocked(c)) return;
        if (Engine.active || !enabled(c)) return;
        try {
            c.startForegroundService(new Intent(c, Engine.class).setAction(ACTION));
        } catch (IllegalStateException | SecurityException e) {
            // Do not try alarms or workarounds when a device blocks background launch.
            clear(c);
        }
    }

    // Keep this preference independent of running intent and app version.
    static synchronized int port(Context c) {
        if (!unlocked(c)) return 0;
        try (DataInputStream in = new DataInputStream(file(c, "panel.port").openRead())) {
            int port = in.readInt();
            return port >= 1024 && port <= 65535 && in.read() == -1 ? port : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    static synchronized void port(Context c, int port) {
        if (port < 1024 || port > 65535 || !unlocked(c)) return;
        AtomicFile f = file(c, "panel.port");
        FileOutputStream raw = null;
        try {
            raw = f.startWrite();
            new DataOutputStream(raw).writeInt(port);
            f.finishWrite(raw);
        } catch (IOException e) {
            if (raw != null) f.failWrite(raw);
        }
    }
}
