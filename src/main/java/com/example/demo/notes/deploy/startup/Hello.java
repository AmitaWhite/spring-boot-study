package com.example.demo.notes.deploy.startup;

/** B1 기준선: 스프링 없이 JVM 이 뜨고 main 하나를 도는 데 드는 시간. */
public final class Hello {

    private Hello() {
    }

    public static void main(String[] args) {
        System.out.println("hello");
    }
}
