package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.PointMapper;
import org.springframework.stereotype.Service;

/** 방식 ④ — mapper 호출을 try-catch 하고 Boolean 을 돌려준다. */
@Service
public class PointService {

    private final PointMapper mapper;

    public PointService(PointMapper mapper) {
        this.mapper = mapper;
    }

    public Boolean save(long orderId, int amount) {
        Probe.here("PointService.save");
        try {
            mapper.insert(orderId, amount);
            return true;
        } catch (Exception e) {
            System.out.println("      [PointService] 포인트 저장 실패");
            return false;
        }
    }
}
