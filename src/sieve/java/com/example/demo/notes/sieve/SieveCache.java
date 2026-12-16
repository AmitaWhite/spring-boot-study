package com.example.demo.notes.sieve;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * 노트에 싣는 읽기 쉬운 SIEVE. 한 스레드용(여러 스레드라면 SpeedLab 의 ConcSieve 참고).
 * CheckLab 이 참조 구현과 요청 하나하나 견준다.
 */
public final class SieveCache<K, V> {

    private static final class Node<K, V> {
        final K key;
        V value;
        boolean visited;
        Node<K, V> newer; // head 쪽
        Node<K, V> older; // tail 쪽

        Node(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    private final int capacity;
    private final Map<K, Node<K, V>> map = new HashMap<>();
    private Node<K, V> head; // 가장 새것
    private Node<K, V> tail; // 가장 오래된 것
    private Node<K, V> hand; // 다음에 볼 자리(null 이면 tail 부터)

    public SieveCache(int capacity) {
        this.capacity = capacity;
    }

    /** 있으면 돌려주고, 없으면 loader 로 만들어 넣는다. */
    public V get(K key, Function<K, V> loader) {
        Node<K, V> n = map.get(key);
        if (n != null) {
            n.visited = true; // 적중: 비트 하나만 켠다
            return n.value;
        }
        if (map.size() == capacity) {
            evict();
        }
        Node<K, V> x = new Node<>(key, loader.apply(key));
        x.older = head; // 새것은 언제나 head 에
        if (head != null) {
            head.newer = x;
        }
        head = x;
        if (tail == null) {
            tail = x;
        }
        map.put(key, x);
        return x.value;
    }

    private void evict() {
        Node<K, V> o = hand != null ? hand : tail;
        while (o.visited) {
            o.visited = false; // 살려 두되 비트를 끈다(제자리에 남는다)
            o = o.newer != null ? o.newer : tail; // head 를 지나면 tail 로
        }
        hand = o.newer; // 다음에는 버린 자리의 한 칸 head 쪽부터
        unlink(o);
        map.remove(o.key);
    }

    private void unlink(Node<K, V> n) {
        if (n.newer != null) {
            n.newer.older = n.older;
        } else {
            head = n.older;
        }
        if (n.older != null) {
            n.older.newer = n.newer;
        } else {
            tail = n.newer;
        }
    }

    public int size() {
        return map.size();
    }
}
