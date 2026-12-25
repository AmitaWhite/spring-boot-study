package com.example.demo.notes.aop.reader;

import com.example.demo.notes.aop.Timed;
import org.springframework.stereotype.Service;

/** 2-1. 스캔으로 빈이 되는 서비스. */
@Service
public class ReaderService {
    @Timed
    public String place() {
        return "주문";
    }
}
