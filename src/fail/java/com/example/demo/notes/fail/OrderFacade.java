package com.example.demo.notes.fail;

import com.example.demo.notes.fail.svc.CouponService;
import com.example.demo.notes.fail.svc.DeliveryService;
import com.example.demo.notes.fail.svc.ItemService;
import com.example.demo.notes.fail.svc.OrderService;
import com.example.demo.notes.fail.svc.PointService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고치기 전의 통합 저장 메서드. 서비스 다섯을 차례로 부르고, 돌려받은 값은 보지 않는다.
 * delivery.save 가 throws Exception 이라 이 메서드도 throws Exception 이 됐다.
 */
@Service
public class OrderFacade {

    private final OrderService orders;
    private final ItemService items;
    private final DeliveryService delivery;
    private final PointService points;
    private final CouponService coupons;

    /** 마지막 호출이 끝나기 직전의 rollback-only 표시 (예외로 끝나면 null) */
    public static volatile Boolean lastRollbackOnly;

    public OrderFacade(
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
    public void placeOrder(Order o) throws Exception {
        body(o);
    }

    /** 같은 몸통, 체크 예외에도 롤백하도록 */
    @Transactional(rollbackFor = Exception.class)
    public void placeOrderRollbackFor(Order o) throws Exception {
        body(o);
    }

    private void body(Order o) throws Exception {
        lastRollbackOnly = null;
        orders.save(o.id());
        items.saveAll(o.id(), o.skus(), o.itemStyle());
        delivery.save(o.id(), o.addr());
        points.save(o.id(), o.point());
        coupons.use(o.coupon());
        lastRollbackOnly = Probe.rollbackOnly();
    }
}
