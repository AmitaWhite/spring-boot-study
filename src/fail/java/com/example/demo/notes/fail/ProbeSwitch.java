package com.example.demo.notes.fail;

/** 다른 패키지(sc)에서 Probe 를 켜고 끈다 */
public final class ProbeSwitch {

    private ProbeSwitch() {
    }

    public static void on(boolean v) {
        Probe.on = v;
    }
}
