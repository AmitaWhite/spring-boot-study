package com.example.demo.practice.session;

/** (주어진 것) 사용자 id 를 세션 유틸에서 꺼내 쓰는 저장 서비스. 실제로는 이런 곳이 수백 군데다. */
class OrderSaveService {
    String save(String item) {
        return "주문(" + item + ") by " + SessionUtility.getUserId();
    }
}
