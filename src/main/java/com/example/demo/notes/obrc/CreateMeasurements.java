package com.example.demo.notes.obrc;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 1BRC 입력 파일 생성기. 한 줄 = "관측소이름;기온\n", 기온은 -99.9 ~ 99.9 소수 한 자리.
 *
 * <pre>
 * java -cp build/classes/java/main com.example.demo.notes.obrc.CreateMeasurements 100000000 build/obrc/m100m.txt
 * </pre>
 *
 * 관측소 목록과 연평균 기온은 이 저장소에서 새로 정한 값이다(대략적인 실제 기후).
 * 원조 챌린지(github.com/gunnarmorling/1brc)처럼 "평균 ± 정규분포(표준편차 10)"로 기온을 뽑는다.
 * 블록마다 시드가 정해져 있어서 몇 번을 만들어도 같은 파일이 나온다.
 */
public class CreateMeasurements {

    record Station(String name, double mean) {}

    // 한글 이름(3바이트 UTF-8)과 악센트 있는 이름(2바이트)을 섞어 "바이트 ≠ 글자"를 일부러 넣었다
    static final Station[] STATIONS = {
            new Station("서울", 12.5), new Station("부산", 14.7), new Station("인천", 12.1),
            new Station("대구", 14.1), new Station("대전", 13.0), new Station("광주", 13.8),
            new Station("울산", 14.2), new Station("제주", 15.7), new Station("수원", 12.4),
            new Station("춘천", 11.1), new Station("강릉", 13.1), new Station("전주", 13.3),
            new Station("포항", 14.4), new Station("목포", 14.0), new Station("안동", 12.0),
            new Station("청주", 12.6), new Station("여수", 14.4), new Station("속초", 12.5),
            new Station("원주", 11.6), new Station("서귀포", 16.9), new Station("Tokyo", 15.4),
            new Station("Osaka", 16.9), new Station("Sapporo", 8.9), new Station("Naha", 23.1),
            new Station("Beijing", 12.9), new Station("Shanghai", 16.7), new Station("Hong Kong", 23.3),
            new Station("Taipei", 23.0), new Station("Harbin", 4.2), new Station("Ürümqi", 7.4),
            new Station("Ulaanbaatar", -0.4), new Station("Manila", 28.4), new Station("Hanoi", 23.6),
            new Station("Ho Chi Minh City", 27.4), new Station("Bangkok", 28.6), new Station("Singapore", 27.0),
            new Station("Kuala Lumpur", 27.3), new Station("Jakarta", 26.7), new Station("Delhi", 25.0),
            new Station("Mumbai", 27.2), new Station("Chennai", 28.6), new Station("Kathmandu", 18.1),
            new Station("Dhaka", 25.9), new Station("Karachi", 26.0), new Station("Kabul", 12.1),
            new Station("Tehran", 17.0), new Station("Baghdad", 22.8), new Station("Riyadh", 26.0),
            new Station("Dubai", 28.0), new Station("Doha", 27.6), new Station("Istanbul", 13.9),
            new Station("Ankara", 12.0), new Station("Tbilisi", 13.3), new Station("Almaty", 10.0),
            new Station("Tashkent", 14.8), new Station("Moscow", 5.8), new Station("Saint Petersburg", 5.8),
            new Station("Novosibirsk", 1.7), new Station("Yakutsk", -8.8), new Station("Norilsk", -9.8),
            new Station("Kyiv", 8.4), new Station("Warsaw", 8.5), new Station("Kraków", 8.7),
            new Station("Prague", 8.4), new Station("Vienna", 10.4), new Station("Budapest", 11.1),
            new Station("Berlin", 10.3), new Station("Hamburg", 9.6), new Station("München", 9.1),
            new Station("Zürich", 9.3), new Station("Genève", 10.6), new Station("Paris", 12.3),
            new Station("Lyon", 12.5), new Station("Marseille", 15.8), new Station("London", 11.3),
            new Station("Edinburgh", 9.3), new Station("Dublin", 9.8), new Station("Amsterdam", 10.2),
            new Station("Brussels", 10.5), new Station("Copenhagen", 9.1), new Station("Malmö", 8.9),
            new Station("Stockholm", 6.6), new Station("Oslo", 5.7), new Station("Helsinki", 5.9),
            new Station("Reykjavík", 4.3), new Station("Tromsø", 3.1), new Station("Madrid", 15.0),
            new Station("Barcelona", 18.2), new Station("Sevilla", 19.2), new Station("Lisboa", 17.5),
            new Station("Roma", 15.2), new Station("Milano", 13.1), new Station("Napoli", 15.9),
            new Station("Athens", 18.5), new Station("Sofia", 10.6), new Station("Bucureşti", 11.0),
            new Station("Beograd", 12.5), new Station("Cairo", 22.1), new Station("Alexandria", 20.3),
            new Station("Casablanca", 18.4), new Station("Marrakech", 19.6), new Station("Tunis", 18.4),
            new Station("Lagos", 26.8), new Station("Accra", 26.4), new Station("Dakar", 24.0),
            new Station("Nairobi", 17.8), new Station("Addis Ababa", 16.0), new Station("Kinshasa", 25.3),
            new Station("Johannesburg", 15.5), new Station("Cape Town", 16.2), new Station("Antananarivo", 18.6),
            new Station("Sydney", 18.3), new Station("Melbourne", 15.1), new Station("Brisbane", 21.0),
            new Station("Perth", 18.7), new Station("Darwin", 27.6), new Station("Hobart", 12.7),
            new Station("Auckland", 15.2), new Station("Wellington", 12.9), new Station("Honolulu", 25.4),
            new Station("Anchorage", 2.8), new Station("Vancouver", 10.4), new Station("Seattle", 11.3),
            new Station("San Francisco", 14.6), new Station("Los Angeles", 18.6), new Station("Las Vegas", 20.3),
            new Station("Phoenix", 23.9), new Station("Denver", 10.4), new Station("Chicago", 9.8),
            new Station("Minneapolis", 7.8), new Station("Houston", 20.8), new Station("Miami", 24.9),
            new Station("Atlanta", 16.5), new Station("Washington DC", 14.6), new Station("New York City", 12.9),
            new Station("Boston", 10.9), new Station("Toronto", 9.4), new Station("Montréal", 6.8),
            new Station("Winnipeg", 3.0), new Station("Yellowknife", -4.3), new Station("Mexico City", 17.5),
            new Station("Guatemala City", 20.4), new Station("Havana", 25.2), new Station("Panama City", 28.0),
            new Station("Bogotá", 13.1), new Station("Caracas", 21.4), new Station("Quito", 14.0),
            new Station("Lima", 19.2), new Station("La Paz", 8.0), new Station("São Paulo", 19.2),
            new Station("Rio de Janeiro", 23.8), new Station("Brasília", 21.2), new Station("Manaus", 27.4),
            new Station("Buenos Aires", 17.9), new Station("Santiago", 14.6), new Station("Montevideo", 16.4),
            new Station("Ushuaia", 5.7), new Station("McMurdo Station", -17.4), new Station("Nuuk", -1.4),
    };

    static final int BLOCK_ROWS = 1_000_000;

    public static void main(String[] args) throws Exception {
        long rows = Long.parseLong(args[0].replace("_", ""));
        Path out = Path.of(args[1]);
        if (out.getParent() != null) Files.createDirectories(out.getParent());

        byte[][] names = new byte[STATIONS.length][];
        for (int i = 0; i < STATIONS.length; i++) {
            names[i] = (STATIONS[i].name() + ";").getBytes(StandardCharsets.UTF_8);
        }

        long blocks = (rows + BLOCK_ROWS - 1) / BLOCK_ROWS;
        int threads = Runtime.getRuntime().availableProcessors();
        long start = System.nanoTime();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads);
             OutputStream os = Files.newOutputStream(out)) {
            // 블록을 병렬로 만들되, 파일에는 블록 번호 순서대로 쓴다 → 결과가 항상 같다
            List<Future<byte[]>> window = new ArrayList<>();
            long next = 0;
            for (long written = 0; written < blocks; written++) {
                while (next < blocks && window.size() < threads * 2) {
                    long b = next++;
                    int n = (int) Math.min(BLOCK_ROWS, rows - b * BLOCK_ROWS);
                    window.add(pool.submit(() -> block(b, n, names)));
                }
                os.write(window.remove(0).get());
                if ((written + 1) % 100 == 0) {
                    System.err.printf("%,d / %,d 행%n", (written + 1) * BLOCK_ROWS, rows);
                }
            }
        }
        System.err.printf("완료: %s (%,d bytes, %.1f초)%n", out, Files.size(out),
                (System.nanoTime() - start) / 1e9);
    }

    static byte[] block(long blockNo, int n, byte[][] names) {
        SplittableRandom rnd = new SplittableRandom(0x1B2CL ^ blockNo * 0x9E3779B97F4A7C15L);
        byte[] buf = new byte[n * 32];  // 이름 최대 17바이트 + ";-99.9\n" → 한 줄 32바이트면 넉넉
        int p = 0;
        for (int i = 0; i < n; i++) {
            int s = rnd.nextInt(STATIONS.length);
            byte[] name = names[s];
            System.arraycopy(name, 0, buf, p, name.length);
            p += name.length;
            double t = STATIONS[s].mean() + gaussian(rnd) * 10;
            int tenths = (int) Math.round(Math.max(-99.9, Math.min(99.9, t)) * 10);
            if (tenths < 0) { buf[p++] = '-'; tenths = -tenths; }
            if (tenths >= 100) buf[p++] = (byte) ('0' + tenths / 100);
            buf[p++] = (byte) ('0' + tenths / 10 % 10);
            buf[p++] = '.';
            buf[p++] = (byte) ('0' + tenths % 10);
            buf[p++] = '\n';
        }
        return java.util.Arrays.copyOf(buf, p);
    }

    // Box–Muller. SplittableRandom 에는 nextGaussian 이 17 부터 있지만, 버전 차이 없이 같은 값을 내려고 직접 쓴다
    static double gaussian(SplittableRandom rnd) {
        double u1 = rnd.nextDouble(), u2 = rnd.nextDouble();
        return Math.sqrt(-2 * Math.log(1 - u1)) * Math.cos(2 * Math.PI * u2);
    }
}
