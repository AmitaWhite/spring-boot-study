package com.example.demo.practice.session;

/** (주어진 것) OrderSaveService 와 같다. 세션 유틸을 직접 부른다. */
class PointSaveService {
    String save(int point) {
        return "포인트(" + point + ") by " + SessionUtility.getUserId();
    }
}
