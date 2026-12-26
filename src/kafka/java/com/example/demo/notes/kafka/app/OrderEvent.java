package com.example.demo.notes.kafka.app;

/** poison 시나리오의 JSON 메시지 {"id":1,"type":"CREATED"}. */
public record OrderEvent(long id, String type) {}
