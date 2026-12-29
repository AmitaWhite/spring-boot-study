package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.Stock;
import com.example.demo.notes.tx.domain.StockRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Profile("tx")
public class ReadOnlyLab {

    private final StockRepository stocks;
    private final EntityManager em;

    public ReadOnlyLab(StockRepository stocks, EntityManager em) {
        this.stocks = stocks;
        this.em = em;
    }

    @Transactional
    public void modify(long id) {
        Stock s = stocks.findById(id).orElseThrow();
        s.decrease();
        print("readOnly=false");
    }

    @Transactional(readOnly = true)
    public void modifyInReadOnly(long id) {
        Stock s = stocks.findById(id).orElseThrow();
        s.decrease(); // 자바 객체는 바뀐다. 커밋 때 UPDATE 가 나가는지 본다
        print("readOnly=true ");
    }

    private void print(String label) {
        Session session = em.unwrap(Session.class);
        System.out.printf(
                "    [%s] 트랜잭션 readOnly=%s, flush 모드=%s%n",
                label,
                TransactionSynchronizationManager.isCurrentTransactionReadOnly(),
                session.getHibernateFlushMode());
    }
}
