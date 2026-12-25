package com.example.demo.notes.same.proxy;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/**
 * 이 패키지의 엔티티만 올리는 작은 Boot 설정. 컴포넌트 스캔은 없다.
 * 엔티티 찾기는 이 클래스의 패키지(…same.proxy)에서만 한다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
public class ProxyJpa {
}
