package com.falconova.spark;

/** Plain JVM checks for the resource math. No Android context or device needed. */
public final class HostPolicyTest {
    private static final long G = 1L << 30, M = 1L << 20;
    private static int count;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Resource policy check " + (count + 1));
        count++;
    }

    public static void main(String[] args) {
        check(Host.Policy.cpuLimit(1) == 1);
        check(Host.Policy.cpuLimit(4) == 4);
        check(Host.Policy.cpuLimit(12) == 4);
        check(Host.Policy.reserve(1, 2*G, 120*M) == 256);
        check(Host.Policy.reserve(3, 8*G, 512*M) == 640);
        check(Host.Policy.reserve(3, 8*G, 512*M+1) == 641);
        check(Host.Policy.requiredRam(1, 512, 384) == 896*M);
        check(Host.Policy.requiredRam(2, 1536, 384) == 1920*M);
        check(Host.Policy.requiredRam(3, 2048, 384) == 2432*M);
        check(Host.Policy.requiredRam(3, 4096, 640) == 4736*M);
        check(Host.Policy.requiredRam(3, 512, 640) == 2688*M);
        check(Host.Policy.requiredRam(1, 512, 256) == 768*M);
        check(Host.Policy.ram(1, 2*G, 1*G, 256) == 768);
        check(Host.Policy.ram(3, 8*G, 4*G, 640) == 3072);
        check(Host.Policy.ram(3, 16*G, 10*G, 1024) == 4096);
        check(Host.Policy.cpus(3, 8, 8*G, 4*G, 640, false) == 4);
        check(Host.Policy.cpus(3, 8, 8*G, 4*G, 640, true) == 1);
        check(Host.Policy.cpus(3, 8, 8*G, 2*G, 640, false) == 1);
        check(Host.Policy.cpus(2, 6, 8*G, 4*G, 640, false) == 3);
        check(Host.Policy.cpus(1, 8, 8*G, 4*G, 640, false) == 2);
        check(Host.Policy.storageReserve(1, 8*G, 0, false) == 1);
        check(Host.Policy.storageReserve(1, 8*G, 2, false) == 2);
        check(Host.Policy.storageReserve(1, 8*G, 0, true) == 2);
        check(Host.Policy.storageReserve(3, 110*G, 8, false) == 3);
        check(Host.Policy.storageReserve(3, 512*G, 0, false) == 4);
        for (int mode = 0; mode <= 3; mode++) {
            for (int cores = 1; cores <= 16; cores++) {
                int last = 0;
                for (long available = 0; available <= 8*G; available += 128*M) {
                    int cpu = Host.Policy.cpus(mode, cores, 8*G, available, 640, false);
                    int ram = Host.Policy.ram(mode, 8*G, available, 640);
                    check(cpu >= 1 && cpu >= last && cpu <= Host.Policy.cpuLimit(cores));
                    check(cpu <= Math.max(1, cores/2));
                    check(ram >= Host.MIN[mode] && ram % 256 == 0);
                    if (ram > Host.MIN[mode]) check((ram + 1024L)*M <= available);
                    last = cpu;
                }
            }
        }
        System.out.println("Passed " + count + " resource policy checks");
    }
}
