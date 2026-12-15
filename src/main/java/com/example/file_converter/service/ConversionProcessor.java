package com.example.file_converter.service;

import com.example.file_converter.converter.ConversionOutput;
import com.example.file_converter.converter.Converter;
import com.example.file_converter.converter.ConverterResolver;
import com.example.file_converter.entity.Inbox;
import com.example.file_converter.entity.Status;
import com.example.file_converter.event.FileUploadedEvent;
import com.example.file_converter.repository.InboxRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class ConversionProcessor {

    private final MinioStorageService storage;
    private final ConverterResolver resolver;
    private final InboxRepository inboxRepository;
    private final ResultWriter resultWriter;
    private final String outputBucket;

    public ConversionProcessor(MinioStorageService storage,
                               ConverterResolver resolver,
                               InboxRepository inboxRepository,
                               ResultWriter resultWriter,
                               @Value("${minio.bucket.output}") String outputBucket) {
        this.storage = storage;
        this.resolver = resolver;
        this.inboxRepository = inboxRepository;
        this.resultWriter = resultWriter;
        this.outputBucket = outputBucket;
    }

    private void rollback(UUID eventId, List<ConversionOutput> uploaded) {
        for (ConversionOutput pdf : uploaded) {
            try {
                storage.delete(outputBucket, pdf.objectKey());
            } catch (Exception cleanupError) {
                log.warn("Не удалось удалить {} из MinIO", pdf.objectKey(), cleanupError);
            }
        }
        inboxRepository.findById(eventId).ifPresent(inbox -> {
            inbox.setStatus(Status.FAILED);
            inbox.setProcessedAt(Instant.now());
            inboxRepository.save(inbox);
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public void process(FileUploadedEvent event) throws Exception {
        UUID eventId = UUID.fromString(event.eventId());

        if (inboxRepository.existsById(eventId)) {
            log.info("Событие {} уже обработано — пропускаем", eventId);
            return;
        }

        Inbox inbox = new Inbox();
        inbox.setEventId(eventId);
        inbox.setStatus(Status.PROCESSING);
        inbox.setProcessedAt(Instant.now());
        inboxRepository.save(inbox);

        String sourceBucket = event.bucket();
        String sourceKey = event.filePath();
        List<ConversionOutput> uploaded = new ArrayList<>();

        try {
            Converter converter = resolver.resolve(sourceKey)
                    .orElseThrow(() -> new IllegalArgumentException("Нет конвертера для файла " + sourceKey));

            byte[] source = storage.download(sourceBucket, sourceKey);
            List<ConversionOutput> pdfs = converter.convert(source, sourceKey);
            for (ConversionOutput pdf : pdfs) {
                storage.upload(outputBucket, pdf.objectKey(), pdf.content(), "application/pdf");
                uploaded.add(pdf);
            }

            resultWriter.writeSuccess(event, pdfs);

            log.info("Файл {} сконвертирован, PDF: {}", sourceKey,
                    pdfs.stream().map(ConversionOutput::objectKey).toList());
        } catch (Exception e) {
            log.error("Обработка события {} упала, откатываем результат", eventId, e);
            deleteUploaded(uploaded);
            throw e;
        }
    }

    private void deleteUploaded(List<ConversionOutput> uploaded) {
        for (ConversionOutput pdf : uploaded) {
            try {
                storage.delete(outputBucket, pdf.objectKey());
            } catch (Exception cleanupError) {
                log.warn("Не удалось удалить {} из MinIO", pdf.objectKey(), cleanupError);
            }
        }
    }
}