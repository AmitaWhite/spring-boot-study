package com.example.demo.notes.kafka.app;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class LabConfig {

    /** 파티션을 받고(assign) 내놓는(revoke · lost) 순간을 사건 줄로 찍는다. */
    @Bean
    ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>> labRebalanceEvents() {
        return c -> c.getContainerProperties().setConsumerRebalanceListener(new ConsumerAwareRebalanceListener() {
            @Override
            public void onPartitionsRevokedBeforeCommit(Consumer<?, ?> consumer, Collection<TopicPartition> parts) {
                LabApp.ev("revoke", -1, -1, null, null, names(parts));
            }

            @Override
            public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> parts) {
                LabApp.ev("assign", -1, -1, null, null, names(parts));
            }

            @Override
            public void onPartitionsLost(Consumer<?, ?> consumer, Collection<TopicPartition> parts) {
                LabApp.ev("lost", -1, -1, null, null, names(parts));
            }
        });
    }

    private static String names(Collection<TopicPartition> parts) {
        return parts.stream().map(TopicPartition::partition).sorted().toList().toString();
    }

    /** lab.errors=dlt: 1초 간격으로 2번 더 해 보고, 그래도 안 되면 <토픽>-dlt 로 보낸다. */
    @Bean
    @ConditionalOnProperty(name = "lab.errors", havingValue = "dlt")
    CommonErrorHandler dltErrorHandler(KafkaProperties props) {
        Map<String, Object> p = new HashMap<>(props.buildProducerProperties(null));
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        @SuppressWarnings({"unchecked", "rawtypes"})
        Serializer<Object> keys = (Serializer) new StringSerializer();
        // 값은 문자열이거나(처리 실패), 읽지 못한 날 바이트(역직렬화 실패)다
        Serializer<Object> values = new DelegatingByTypeSerializer(
                Map.of(byte[].class, new ByteArraySerializer(), String.class, new StringSerializer()));
        KafkaTemplate<Object, Object> dlt = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(p, keys, values));
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(dlt), new FixedBackOff(1000L, 2L));
    }

    /** 컨테이너가 실제로 쓰는 값(커밋 방식 · 오류 처리기)을 찍는다. */
    @EventListener(ApplicationReadyEvent.class)
    void report(ApplicationReadyEvent e) {
        var reg = e.getApplicationContext()
                .getBeanProvider(KafkaListenerEndpointRegistry.class)
                .getIfAvailable();
        if (reg == null || reg.getListenerContainer("lab") == null) {
            return;
        }
        MessageListenerContainer c = reg.getListenerContainer("lab");
        var cp = c.getContainerProperties();
        CommonErrorHandler h = ((ConcurrentMessageListenerContainer<?, ?>) c).getCommonErrorHandler();
        LabApp.info("ackMode=" + cp.getAckMode() + " · syncCommits=" + cp.isSyncCommits() + " · errorHandler="
                + (h == null ? "null(컨테이너 기본)" : h.getClass().getSimpleName()));
    }
}
