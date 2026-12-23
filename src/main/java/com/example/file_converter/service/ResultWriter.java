package com.example.file_converter.service;

import com.example.file_converter.converter.ConversionOutput;
import com.example.file_converter.entity.Inbox;
import com.example.file_converter.entity.Outbox;
import com.example.file_converter.entity.Status;
import com.example.file_converter.event.FileConvertedEvent;
import com.example.file_converter.event.FileUploadedEvent;
import com.example.file_converter.repository.InboxRepository;
import com.example.file_converter.repository.OutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ResultWriter {

    private final InboxRepository inboxRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final String outputBucket;

    public ResultWriter(InboxRepository inboxRepository,
                        OutboxRepository outboxRepository,
                        ObjectMapper objectMapper,
                        @Value("${minio.bucket.output}") String outputBucket) {
        this.inboxRepository = inboxRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.outputBucket = outputBucket;
    }

    @Transactional
    public void writeSuccess(FileUploadedEvent event, List<ConversionOutput> pdfs) {
        Inbox inbox = inboxRepository.findById(UUID.fromString(event.eventId()))
                .orElseThrow(() -> new IllegalStateException(
                        "Нет отметки PROCESSING для события " + event.eventId()));
        inbox.setStatus(Status.PROCESSED);
        inbox.setProcessedAt(Instant.now());
        inboxRepository.save(inbox);

        UUID outgoingEventId = UUID.randomUUID();
        FileConvertedEvent outgoing = new FileConvertedEvent(
                outgoingEventId.toString(),
                "FileConverted",
                event.eventId(),
                Instant.now().toString(),
                new FileConvertedEvent.Payload(
                        event.bucket(),
                        event.filePath(),
                        pdfs.stream()
                                .map(pdf -> new FileConvertedEvent.Output(outputBucket, pdf.objectKey()))
                                .toList())
        );

        Outbox outbox = new Outbox();
        outbox.setId(outgoingEventId);
        outbox.setStatus(Status.PENDING);
        outbox.setPayload(toJson(outgoing));
        outboxRepository.save(outbox);
    }

    private String toJson(FileConvertedEvent event) {
        return objectMapper.writeValueAsString(event);
    }
}