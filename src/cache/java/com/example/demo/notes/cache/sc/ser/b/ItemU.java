package com.example.demo.notes.cache.sc.ser.b;

/** S3 직렬화 실험: 필드 추가(stock). serialVersionUID 를 1L 로 고정했다. */
public class ItemU implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    public long id;
    public String name;
    public int price;
    public int stock;
}
