package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.CouponMapper;
import org.springframework.stereotype.Service;

/** 방식 ⑤ — mapper 반환값(바뀐 행 수)으로 성공 여부를 본다. */
@Service
public class CouponService {

    private final CouponMapper mapper;

    public CouponService(CouponMapper mapper) {
        this.mapper = mapper;
    }

    public boolean use(String code) {
        Probe.here("CouponService.use");
        int rows = mapper.markUsed(code);
        if (rows == 0) {
            System.out.println("      [CouponService] 쓸 수 있는 쿠폰이 아니다: " + code);
            return false;
        }
        return true;
    }
}
