package com.example.demo.notes.cache.sc.ser.a;

/** S3 직렬화 실험: 처음 배포한 모양. serialVersionUID 를 적지 않았다(클래스 모양으로 자동 계산). */
public class ItemN implements java.io.Serializable {

    public long id;
    public String name;
    public int price;
}
