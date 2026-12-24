package com.example.demo.notes.mb.app;

import java.util.List;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 3절: 목록을 읽고, 트랜잭션 안에서 use 로 손댄다. */
@Service
public class OrderService {

    private final OrderMapper mapper;

    public OrderService(OrderMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public <T> T read(Function<OrderMapper, List<Order>> query, Function<List<Order>, T> use) {
        return use.apply(query.apply(mapper));
    }

    /** 트랜잭션 안에서 읽기만 하고 목록을 그대로 돌려준다(손대는 건 밖에서) */
    @Transactional
    public List<Order> readOnly(Function<OrderMapper, List<Order>> query) {
        return query.apply(mapper);
    }
}
