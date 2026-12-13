package com.falconova.spark;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.List;

/** Disposable guest swap. Call only while the VM is stopped. */
final class SwapDisk {
    private SwapDisk() {}

    static void prepare(Host h, int gib, List<String> qemuArgs) throws IOException {
        if (gib != 0 && gib != 2 && gib != 4 && gib != 8) {
            throw new IOException("Unsupported swap size");
        }
        Path root = h.root.toPath();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Private machine directory unavailable");
        }
        Path swap = root.resolve("swap.raw");
        if (Files.exists(swap, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(swap, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Unexpected swap file type");
            }
            // Unlink, never truncate or reuse guest memory from an earlier run.
            Files.delete(swap);
        }
        if (gib == 0) return;

        h.refresh();
        if (h.free < (gib + 2L) * Host.GB) {
            throw new IOException("Swap requires " + (gib + 2) + " GiB free including the device reserve");
        }
        long bytes = gib * Host.GB;
        // Exclusive creation prevents following a replacement link. Writing
        // just the final zero byte leaves all preceding blocks sparse.
        try (FileChannel channel = FileChannel.open(swap, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, StandardOpenOption.SPARSE)) {
            if (channel.write(ByteBuffer.allocate(1), bytes - 1) != 1 || channel.size() != bytes) {
                throw new IOException("Unable to size guest swap");
            }
            channel.force(true);
        }
        Collections.addAll(qemuArgs,
                "-drive", "if=none,id=sparkswap,file=swap.raw,format=raw,discard=unmap",
                "-device", "virtio-blk-device,drive=sparkswap,serial=SPARK-SWAP-V1-" + gib + "G");
    }
}
