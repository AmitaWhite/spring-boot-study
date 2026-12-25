package com.example.demo.notes.jmm;

import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.I_Result;

// 한 스레드가 설정 객체를 만들어 필드에 걸어 둔다. 다른 스레드가 그 필드를 읽는다.
// r1 = -1(아직 안 걸림), 0(걸렸는데 안의 값이 비어 보임), 42(다 보임)
public class Publication {

    static final class PlainConfig {
        int timeout;

        PlainConfig() {
            timeout = 42;
        }
    }

    static final class FinalConfig {
        final int timeout;

        FinalConfig() {
            timeout = 42;
        }
    }

    @JCStressTest
    @Outcome(
            id = {"-1", "42"},
            expect = Expect.ACCEPTABLE,
            desc = "안 걸렸거나 다 보였다")
    @Outcome(id = "0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "객체는 보이는데 값이 비었다")
    @State
    public static class Plain {
        PlainConfig config;

        @Actor
        public void publish() {
            config = new PlainConfig();
        }

        @Actor
        public void read(I_Result r) {
            PlainConfig c = config;
            r.r1 = (c == null) ? -1 : c.timeout;
        }
    }

    @JCStressTest
    @Outcome(
            id = {"-1", "42"},
            expect = Expect.ACCEPTABLE,
            desc = "안 걸렸거나 다 보였다")
    @Outcome(id = "0", expect = Expect.FORBIDDEN, desc = "final 필드는 비어 보이면 안 된다")
    @State
    public static class Final {
        FinalConfig config;

        @Actor
        public void publish() {
            config = new FinalConfig();
        }

        @Actor
        public void read(I_Result r) {
            FinalConfig c = config;
            r.r1 = (c == null) ? -1 : c.timeout;
        }
    }
}
