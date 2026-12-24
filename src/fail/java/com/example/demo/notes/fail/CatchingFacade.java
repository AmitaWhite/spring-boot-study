package com.example.demo.notes.fail;

import com.example.demo.notes.fail.Order.ItemStyle;
import com.example.demo.notes.fail.svc.ItemService;
import com.example.demo.notes.fail.svc.OrderService;
import com.example.demo.notes.fail.svc.TxItemService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/** "상품 저장은 실패해도 주문은 살리자" — 바깥에서 catch 하는 통합 메서드 */
@Service
public class CatchingFacade {

    private final OrderService orders;
    private final ItemService items;
    private final TxItemService txItems;

    public static volatile Boolean lastRollbackOnly;

    public CatchingFacade(OrderService orders, ItemService items, TxItemService txItems) {
        this.orders = orders;
        this.items = items;
        this.txItems = txItems;
    }

    /** 안쪽: @Transactional 없는 ItemService */
    @Transactional
    public void plain(Order o) {
        lastRollbackOnly = null;
        orders.save(o.id());
        try {
            items.saveAll(o.id(), o.skus(), ItemStyle.NO_CATCH);
        } catch (RuntimeException e) {
            System.out.println("      [바깥] 상품 저장 실패를 잡았다: " + e.getClass().getSimpleName());
        }
        lastRollbackOnly = Probe.rollbackOnly();
    }

    /** 안쪽: @Transactional 있는 TxItemService (예외를 던진다) */
    @Transactional
    public void tx(Order o) {
        lastRollbackOnly = null;
        orders.save(o.id());
        try {
            txItems.saveAll(o.id(), o.skus());
        } catch (RuntimeException e) {
            System.out.println("      [바깥] 상품 저장 실패를 잡았다: " + e.getClass().getSimpleName());
        }
        lastRollbackOnly = Probe.rollbackOnly();
    }

    /** 안쪽: @Transactional 있는데 스스로 잡고 false 를 돌려주는 TxItemService */
    @Transactional
    public void txQuiet(Order o) {
        lastRollbackOnly = null;
        orders.save(o.id());
        boolean ok = txItems.saveAllQuietly(o.id(), o.skus());
        System.out.println("      [바깥] 상품 저장 결과 = " + ok);
        lastRollbackOnly = Probe.rollbackOnly();
    }

    /** 안쪽: @Transactional 있는 TxItemService 가 체크 예외(new Exception)를 던진다 */
    @Transactional
    public void txChecked(Order o) {
        lastRollbackOnly = null;
        orders.save(o.id());
        try {
            txItems.saveAllChecked(o.id(), o.skus());
        } catch (Exception e) {
            System.out.println("      [바깥] 상품 저장 실패를 잡았다: " + e.getClass().getSimpleName());
        }
        lastRollbackOnly = Probe.rollbackOnly();
    }

    /** 바깥이 false 를 보고 직접 setRollbackOnly() — 예외 없이 정상으로 끝낸다 */
    @Transactional
    public String markOnly(Order o) {
        lastRollbackOnly = null;
        orders.save(o.id());
        boolean ok = txItems.saveAllQuietly(o.id(), o.skus());
        if (!ok) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        lastRollbackOnly = Probe.rollbackOnly();
        return "주문 완료";
    }
}
