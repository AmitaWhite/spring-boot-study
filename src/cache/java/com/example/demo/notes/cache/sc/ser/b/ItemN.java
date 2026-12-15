package com.example.demo.notes.cache.sc.ser.b;

/** S3 직렬화 실험: 필드 추가(stock). serialVersionUID 를 적지 않았다(클래스 모양으로 자동 계산). */
public class ItemN implements java.io.Serializable {

    public long id;
    public String name;
    public int price;
    public int stock;
}
