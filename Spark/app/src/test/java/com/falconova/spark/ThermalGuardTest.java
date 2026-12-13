package com.falconova.spark;

/** Thermal policy tests use simulated readings. No device heating required. */
public final class ThermalGuardTest {
    public static void main(String[] args) {
        check(false, .299f, 0, false, 399);
        check(true, .30f, 0, false, 250);
        check(true, 1.01f, 0, false, 200);
        check(true, Float.NaN, -1, false, 400);
        check(false, Float.NaN, -1, false, 399);
        check(true, Float.NaN, 0, true, 240);
        check(true, Float.NaN, 2, false, 250);
        check(true, 0f, 3, false, Integer.MIN_VALUE);
        check(true, Float.NaN, -1, false, Integer.MIN_VALUE);
        check(false, .2f, 0, false, Integer.MIN_VALUE);
        System.out.println("10 heat guard checks passed");
    }
    static void check(boolean stop,float value,int status,boolean hot,int temperature) {
        if (stop==ThermalGuard.evaluate(value,status,hot,temperature).isEmpty())throw new AssertionError();
    }
}
