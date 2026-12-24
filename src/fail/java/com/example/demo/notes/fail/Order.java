package com.example.demo.notes.fail;

import java.util.List;

/**
 * 주문서 하나. 통합 저장 메서드가 이걸 테이블 다섯에 나눠 저장한다.
 *
 * @param itemStyle 상품 목록을 저장하는 서비스가 실패를 어떻게 다루나 (실험 변수)
 */
public record Order(long id, List<String> skus, String addr, int point, String coupon,
                    ItemStyle itemStyle) {

    public enum ItemStyle {
        /** 잡지 않는다. 예외가 그대로 올라간다 */
        NO_CATCH,
        /** 반복문 안에서 한 건씩 잡고 continue. 끝나면 true */
        CATCH_EACH,
        /** 반복문 밖에서 잡고 false */
        CATCH_ALL
    }

    public static Order normal(long id) {
        return new Order(id, List.of("A", "B", "C"), "서울시 어딘가", 100, "WELCOME",
                ItemStyle.NO_CATCH);
    }

    public Order withSkus(List<String> v) {
        return new Order(id, v, addr, point, coupon, itemStyle);
    }

    public Order withAddr(String v) {
        return new Order(id, skus, v, point, coupon, itemStyle);
    }

    public Order withCoupon(String v) {
        return new Order(id, skus, addr, point, v, itemStyle);
    }

    public Order withItemStyle(ItemStyle v) {
        return new Order(id, skus, addr, point, coupon, v);
    }
}
