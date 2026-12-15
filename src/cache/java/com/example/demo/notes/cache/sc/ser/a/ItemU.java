package com.example.demo.notes.cache.sc.ser.a;

/** S3 직렬화 실험: 처음 배포한 모양. serialVersionUID 를 1L 로 고정했다. */
public class ItemU implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    public long id;
    public String name;
    public int price;
}
