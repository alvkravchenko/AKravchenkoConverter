package com.example.file_converter;

import com.example.file_converter.entity.Status;
import com.example.file_converter.event.FileUploadedEvent;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class ConversionFlowIntegrationTest extends BaseIntegrationTest {

    private static final String INPUT_TOPIC = "file.uploaded";
    private static final String OUTPUT_TOPIC = "pdf.stored";

    @Test
    void eventFromKafka_isConverted_andPublishedToOutputTopic() throws Exception {
        String eventId = UUID.randomUUID().toString();
        given(storage.download("uploaded", "test.txt"))
                .willReturn("Проверка, test".getBytes(StandardCharsets.UTF_8));

        String json = """
                {"eventId":"%s","eventType":"FileUploaded","occurredAt":"%s","bucket":"uploaded","filePath":"test.txt"}
                """.formatted(eventId, Instant.now());

        kafkaTemplate.send(INPUT_TOPIC, json).get();
        awaitInboxStatus(eventId, Status.PROCESSED, Duration.ofSeconds(15));
        scheduler.process();

        String published = pollMessageContaining(OUTPUT_TOPIC, eventId, Duration.ofSeconds(15));

        assertThat(published).contains(eventId);
        assertThat(published).contains("converted");
        assertThat(published).contains("test.pdf");
        assertThat(inboxRepository.findById(UUID.fromString(eventId)))
                .hasValueSatisfying(inbox -> assertThat(inbox.getStatus()).isEqualTo(Status.PROCESSED));
        assertThat(outboxRepository.findByStatusOrderByCreatedAt(Status.PENDING)).isEmpty();
    }

    @Test
    void duplicateEvent_isProcessedOnlyOnce() throws Exception {

        String eventId = UUID.randomUUID().toString();
        FileUploadedEvent event = new FileUploadedEvent(eventId, "FileUploaded",
                "uploaded", "test.txt", Instant.now().toString());
        given(storage.download("uploaded", "test.txt"))
                .willReturn("Проверка, test".getBytes(StandardCharsets.UTF_8));

        processor.process(event);
        processor.process(event);

        assertThat(inboxRepository.findAll()).hasSize(1);
        assertThat(outboxRepository.findAll()).hasSize(1);
    }

    @Test
    void redeliveredEventFromKafka_isIgnoredByListener() throws Exception {

        String eventId = UUID.randomUUID().toString();
        given(storage.download("uploaded", "test.txt"))
                .willReturn("Проверка, test".getBytes(StandardCharsets.UTF_8));

        String json = """
            {"eventId":"%s","eventType":"FileUploaded","occurredAt":"%s","bucket":"uploaded","filePath":"test.txt"}
            """.formatted(eventId, Instant.now());

        kafkaTemplate.send(INPUT_TOPIC, json).get();
        awaitInboxStatus(eventId, Status.PROCESSED, Duration.ofSeconds(15));
        kafkaTemplate.send(INPUT_TOPIC, json).get();

        Thread.sleep(3000);

        assertThat(inboxRepository.findAll()).hasSize(1);
        assertThat(outboxRepository.findAll()).hasSize(1);
        verify(storage, times(1)).download("uploaded", "test.txt");
    }
}