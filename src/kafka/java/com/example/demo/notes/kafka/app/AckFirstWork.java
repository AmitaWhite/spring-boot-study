package com.example.demo.notes.kafka.app;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * "받자마자 커밋하고 처리" 모양. spring.kafka.listener.ack-mode=manual_immediate 와 같이 쓴다.
 * acknowledge() 가 그 자리에서 (오프셋 + 1)을 커밋한다. 그다음에 일한다.
 */
@Component
@ConditionalOnExpression("'${lab.role:consume}' == 'consume' and '${lab.mode:plain}' == 'ackFirst'")
public class AckFirstWork {

    private final long workMs;

    public AckFirstWork(@Value("${lab.workMs:0}") long workMs) {
        this.workMs = workMs;
    }

    @KafkaListener(id = "lab", topics = "${lab.topic}", groupId = "${lab.group}")
    public void on(ConsumerRecord<String, Object> r, Acknowledgment ack) {
        String v = String.valueOf(r.value());
        LabApp.ev("start", r.partition(), r.offset(), r.key(), v, "");
        ack.acknowledge();
        LabApp.sleep(workMs);
        LabApp.ev("done", r.partition(), r.offset(), r.key(), v, "");
    }
}
