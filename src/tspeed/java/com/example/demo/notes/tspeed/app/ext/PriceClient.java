package com.example.demo.notes.tspeed.app.ext;

/** 바깥 가격 API를 부르는 클라이언트(흉내). 테스트에서 목으로 바꿔 보는 대상. */
public interface PriceClient {
    int price(String item);
}
