package com.example.demo.notes.legacy;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 골든 마스터 테스트 (4절) — 무작위 주문 1만 건의 결과를 기록한 파일과 견준다.
 * 기록은 LegacyLab record 로 만든다(고치기 전 코드로).
 */
class GoldenMasterTest {

    @AfterEach
    void reset() {
        Seams.reset();
    }

    @Test
    void 기록과_같다() throws IOException {
        List<String> master;
        try (InputStream in = getClass().getResourceAsStream("/golden/orders.txt")) {
            master = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .toList();
        }
        List<GoldenMaster.Case> cases = GoldenMaster.cases(LegacyLab.SEED, LegacyLab.N);
        if (master.size() != cases.size())
            fail("기록은 " + master.size() + "줄, 주문은 " + cases.size() + "건 — 기록과 생성기가 어긋났다");
        ToLongFunction<Order> impl = Refactors.current();
        List<String> diffs = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            long expected = Long.parseLong(master.get(i).split(" ")[1]);
            long actual = GoldenMaster.run(cases.get(i), impl);
            if (expected != actual) diffs.add(cases.get(i).describe() + " → " + expected + " / " + actual);
        }
        if (!diffs.isEmpty()) {
            fail(String.format("%,d건 중 %,d건 다름%n    처음: %s", cases.size(), diffs.size(), diffs.get(0)));
        }
    }
}
