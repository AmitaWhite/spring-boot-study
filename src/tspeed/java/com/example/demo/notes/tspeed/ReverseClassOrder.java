package com.example.demo.notes.tspeed;

import java.util.Comparator;
import org.junit.jupiter.api.ClassDescriptor;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.ClassOrdererContext;

/** 클래스 이름의 역순(6절). JUnit 이 주는 ClassOrderer.ClassName 의 거꾸로다. */
public class ReverseClassOrder implements ClassOrderer {

    @Override
    public void orderClasses(ClassOrdererContext context) {
        context.getClassDescriptors()
                .sort(Comparator.comparing(
                                (ClassDescriptor d) -> d.getTestClass().getName())
                        .reversed());
    }
}
