package com.falconova.spark;

import static com.falconova.spark.PanelHealth.Event.*;

public class PanelHealthTest {
    private static int checks;
    private static void expect(PanelHealth.Event actual, PanelHealth.Event expected) {
        if (actual != expected) throw new AssertionError(actual + " != " + expected);
        checks++;
    }
    public static void main(String[] args) {
        PanelHealth panel = new PanelHealth(1000);
        expect(panel.observe(2000, null), NONE);
        expect(panel.observe(65000, "HTTP/1.1 204 No content"), NONE);
        expect(panel.observe(150000, "HTTP/1.1 304 Not Modified"), NONE);
        expect(panel.observe(180999, "HTTP/1.1 500 Internal Server Error"), NONE);
        expect(panel.observe(181000, null), DELAYED);
        expect(panel.observe(300000, "HTTP/1.1 503 Service Unavailable"), NONE);
        expect(panel.observe(310000, "HTTP/1.1 307 Temporary Redirect"), ONLINE);
        expect(panel.observe(320000, "HTTP/1.1 200 OK"), NONE);
        expect(panel.observe(330000, null), UNAVAILABLE);
        expect(panel.observe(340000, null), NONE);
        expect(panel.observe(350000, "HTTP/1.1 2000"), NONE);
        expect(panel.observe(360000, "HTTP/1.0 200 OK"), ONLINE);
        expect(new PanelHealth(0).observe(181000, "HTTP/1.1 302 Found"), ONLINE);
        System.out.println("Panel health assertions passed: " + checks);
    }
}
