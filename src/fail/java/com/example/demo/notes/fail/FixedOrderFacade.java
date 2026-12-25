package com.example.demo.notes.fail;

import com.example.demo.notes.fail.svc.CouponService;
import com.example.demo.notes.fail.svc.DeliveryService;
import com.example.demo.notes.fail.svc.ItemService;
import com.example.demo.notes.fail.svc.OrderService;
import com.example.demo.notes.fail.svc.PointService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고친 통합 저장 메서드. 서비스는 그대로 두고, 여기서 실패 신호를 하나로 번역한다.
 * 메서드 안에서 난 실패는 OrderSaveException(언체크, 단계 이름 + cause) 하나로 나간다.
 * 커밋 중에 나는 실패(BATCH flush 등)는 메서드가 끝난 뒤라 감쌀 수 없다.
 */
@Service
public class FixedOrderFacade {

    private final OrderService orders;
    private final ItemService items;
    private final DeliveryService delivery;
    private final PointService points;
    private final CouponService coupons;

    public FixedOrderFacade(
            OrderService orders,
            ItemService items,
            DeliveryService delivery,
            PointService points,
            CouponService coupons) {
        this.orders = orders;
        this.items = items;
        this.delivery = delivery;
        this.points = points;
        this.coupons = coupons;
    }

    @Transactional
    public void placeOrder(Order o) {
        step("주문", () -> orders.save(o.id()));
        require("상품", () -> items.saveAll(o.id(), o.skus(), o.itemStyle()));
        step("배송지", () -> delivery.save(o.id(), o.addr()));
        require("포인트", () -> points.save(o.id(), o.point()));
        require("쿠폰", () -> coupons.use(o.coupon()));
    }

    /**
     * 첫 번째 버전 — require 가 값(Boolean)을 받는다. 그러면 items.saveAll(...) 은
     * require 를 부르기 전에, try 밖에서 돈다. 거기서 난 예외는 단계 이름 없이 그대로 나간다.
     */
    @Transactional
    public void placeOrderV1(Order o) {
        step("주문", () -> orders.save(o.id()));
        requireValue("상품", items.saveAll(o.id(), o.skus(), o.itemStyle()));
        step("배송지", () -> delivery.save(o.id(), o.addr()));
        requireValue("포인트", points.save(o.id(), o.point()));
        requireValue("쿠폰", coupons.use(o.coupon()));
    }

    interface Step {
        void run() throws Exception;
    }

    /** 예외(체크 · 언체크 모두)를 단계 이름을 붙여 감싼다. cause 는 그대로 넘긴다 */
    private static void step(String name, Step s) {
        try {
            s.run();
        } catch (Exception e) {
            throw new OrderSaveException(name, e.getClass().getSimpleName(), e);
        }
    }

    interface Check {
        Boolean run() throws Exception;
    }

    /** 서비스를 try 안에서 부르고, 예외는 감싸고 false 는 예외로 바꾼다 */
    private static void require(String name, Check c) {
        Boolean ok;
        try {
            ok = c.run();
        } catch (Exception e) {
            throw new OrderSaveException(name, e.getClass().getSimpleName(), e);
        }
        requireValue(name, ok);
    }

    /** false(또는 null)를 예외로 바꾼다. 원인은 서비스가 삼켜서 없다 → cause 는 null */
    private static void requireValue(String name, Boolean ok) {
        if (!Boolean.TRUE.equals(ok)) {
            throw new OrderSaveException(name, "서비스가 false 를 돌려줬다", null);
        }
    }
}
