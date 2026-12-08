package com.example.demo.notes.basics;

/**
 * javap 로 바이트코드를 보기 위한 아주 작은 클래스.
 *
 *   javap -c -p build/classes/java/main/com/example/demo/notes/basics/Counter.class
 *
 * count++ 한 줄이 "읽기 → 더하기 → 쓰기" 세 단계로 나뉘는 것을 확인한다.
 */
public class Counter {

    private int count;

    public void increment() {
        count++;
    }

    public int add(int a, int b) {
        int sum = a + b;
        return sum;
    }
}
