package com.example.demo.notes.sieve.pol;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * 진짜 Caffeine 3.2.3 (W-TinyLFU: 작은 창 LRU + 큰 SLRU + 빈도 스케치로 들일지 정하기, 창 크기는 스스로 조정).
 *
 * Spring 의 CaffeineCacheManager(spring.cache.caffeine.spec=maximumSize=…)가 만드는 캐시와 같은 정책이다.
 * executor(Runnable::run): 정리 작업을 별도 스레드가 아니라 호출한 스레드에서 바로 돌려 결과가 흔들리지 않게 한다.
 * 적중 = getIfPresent 가 값을 돌려줌. 미스면 put. (새 키를 넣어도 W-TinyLFU 가 곧바로 내보낼 수 있다.)
 */
public final class CaffeinePol implements Policy {

    final Cache<Integer, Boolean> c;

    public CaffeinePol(int cap) {
        c = Caffeine.newBuilder().maximumSize(cap).executor(Runnable::run).build();
    }

    @Override
    public boolean access(int k) {
        if (c.getIfPresent(k) != null) {
            return true;
        }
        c.put(k, Boolean.TRUE);
        return false;
    }

    public boolean contains(int k) {
        return c.asMap().containsKey(k);
    }

    @Override
    public String name() {
        return "Caffeine";
    }
}
