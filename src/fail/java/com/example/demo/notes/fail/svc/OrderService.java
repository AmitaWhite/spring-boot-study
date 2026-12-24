package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.OrderMapper;
import org.springframework.stereotype.Service;

/** 방식 ① — 아무것도 안 한다. mapper 예외가 그대로 올라간다. */
@Service
public class OrderService {

    private final OrderMapper mapper;

    public OrderService(OrderMapper mapper) {
        this.mapper = mapper;
    }

    public void save(long id) {
        Probe.here("OrderService.save");
        mapper.insert(id, "주문");
    }
}
