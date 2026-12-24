package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.DeliveryMapper;
import org.springframework.stereotype.Service;

/** 방식 ② · ③ — 메서드에 throws Exception 이 붙어 있다. */
@Service
public class DeliveryService {

    private final DeliveryMapper mapper;

    public DeliveryService(DeliveryMapper mapper) {
        this.mapper = mapper;
    }

    public void save(long orderId, String addr) throws Exception {
        Probe.here("DeliveryService.save");
        if (addr == null || addr.isBlank()) {
            throw new Exception("배송지가 비었다");          // 체크 예외
        }
        mapper.insert(orderId, addr);                       // 실패하면 DuplicateKeyException
    }
}
