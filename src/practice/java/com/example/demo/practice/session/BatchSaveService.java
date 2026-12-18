package com.example.demo.practice.session;

import jakarta.servlet.http.HttpSession;
import java.util.List;

/**
 * 여러 저장 서비스를 묶어 "다른 사용자 이름으로" 실행하는 서비스.
 *
 * (주어진 것) saveAllBySwappingSession — 세션 값을 잠깐 바꿨다가 finally 로 되돌리는 옛 방식.
 * TODO 2: saveAll — 세션은 건드리지 말고 SessionUtility.runAs 로 같은 일을 한다. (1단계가 먼저)
 */
class BatchSaveService {

    final OrderSaveService orders = new OrderSaveService();
    final PointSaveService points = new PointSaveService();

    /** 두 저장 사이에 테스트가 끼어드는 틈. 실제로는 그 사이 시간 동안 다른 요청이 들어온다. */
    Runnable midway = () -> {};

    /** (주어진 것) 옛 방식. 예외가 나도 원복은 된다. 그런데 무엇이 문제일까? */
    List<String> saveAllBySwappingSession(Long asUser) {
        HttpSession session = SessionUtility.session();
        Object original = session.getAttribute(SessionUtility.USER_ID);
        session.setAttribute(SessionUtility.USER_ID, asUser);
        try {
            return saveBoth();
        } finally {
            session.setAttribute(SessionUtility.USER_ID, original);
        }
    }

    /** TODO 2: saveBoth() 를 asUser 이름으로 실행한다. 세션에는 한 번도 쓰지 않는다. */
    List<String> saveAll(Long asUser) {
        throw new UnsupportedOperationException("TODO 2: BatchSaveService.saveAll 을 채우세요");
    }

    List<String> saveBoth() {
        String order = orders.save("커피");
        midway.run();
        String point = points.save(100);
        return List.of(order, point);
    }
}
