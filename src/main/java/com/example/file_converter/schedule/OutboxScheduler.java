package com.example.file_converter.schedule;

import com.example.file_converter.entity.Outbox;
import com.example.file_converter.entity.Status;
import com.example.file_converter.repository.OutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxScheduler {

    private static final String OUTPUT_TOPIC = "pdf.stored";

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Scheduled(fixedDelay = 20000)
    public void process() throws Exception {

        List<Outbox> pending = outboxRepository.findByStatusOrderByCreatedAt(Status.PENDING);

        for (Outbox record : pending) {
            kafkaTemplate.send(OUTPUT_TOPIC, record.getId().toString(), record.getPayload()).get();

            record.setStatus(Status.PROCESSED);
            record.setPublishedAt(Instant.now());
            outboxRepository.save(record);

            log.info("Событие {} отправлено в топик {}", record.getId(), OUTPUT_TOPIC);
        }
    }
}