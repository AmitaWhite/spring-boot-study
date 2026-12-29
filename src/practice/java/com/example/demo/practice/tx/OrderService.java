package com.example.demo.practice.tx;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 6단계: study.md 2절 "코드 리뷰 연습"에서 버그를 찾은 그 코드. 테스트(Step6_OrderServiceTest)가 전부 초록이 되게 고친다.
 *
 * 지켜야 할 것
 *  - order(productId, quantity) 의 시그니처 (throws PaymentException 포함)
 *  - PaymentClient · MailSender · 엔티티는 고치지 않는다
 *
 * 고쳐야 할 것은 테스트 이름이 말해 준다. 한 번에 하나씩 초록으로 만들자.
 * 하나를 고쳤더니 다른 게 빨개질 수 있다. 그게 이 단계의 핵심이다.
 *
 * 막히면 (위에서부터 하나씩 펼쳐 보듯이 읽는다)
 *  1. 재고: 읽고-계산하고-쓰지 말고, 수량만큼 빼는 원자적 UPDATE 를 StockRepository 에 만든다 (2단계 decreaseIfAvailable 을 넓힌 것)
 *  2. 결제가 트랜잭션 밖으로 나가면, 결제 실패 시 이미 뺀 재고를 "되돌리는" 짧은 트랜잭션이 필요하다 (이를 보상이라 한다)
 *  3. 짧은 트랜잭션들은 다른 빈에 두거나(자기 호출 주의) TransactionTemplate 으로 범위를 좁힌다
 *  4. 메일은 재고 차감이 커밋된 뒤에 보낸다. 트랜잭션 밖에서 부르거나 @TransactionalEventListener(AFTER_COMMIT) 를 쓴다
 */
@Service
public class OrderService {

    private final StockRepository stocks;
    private final PaymentClient paymentClient;
    private final MailSender mailSender;
    private final OrderHistoryRepository histories;

    public OrderService(
            StockRepository stocks,
            PaymentClient paymentClient,
            MailSender mailSender,
            OrderHistoryRepository histories) {
        this.stocks = stocks;
        this.paymentClient = paymentClient;
        this.mailSender = mailSender;
        this.histories = histories;
    }

    @Transactional
    public synchronized void order(Long productId, int quantity) throws PaymentException {
        saveHistory(productId, quantity); // 실패해도 남아야 하는 "주문 시도" 기록

        Stock stock = stocks.findById(productId).orElseThrow();
        if (stock.getQuantity() < quantity) {
            throw new SoldOutException(productId);
        }
        stock.setQuantity(stock.getQuantity() - quantity);

        paymentClient.pay(productId, quantity); // 외부 결제 API. 실패하면 PaymentException 을 던진다
        mailSender.send(productId, "주문 완료");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveHistory(Long productId, int quantity) {
        histories.save(new OrderHistory(productId, quantity));
    }
}
