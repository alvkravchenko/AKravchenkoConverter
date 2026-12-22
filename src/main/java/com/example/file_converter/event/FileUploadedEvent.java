package com.example.file_converter.event;

public record FileUploadedEvent(
        String eventId,
        String eventType,
        String bucket,
        String filePath,
        String occurredAt
) {
}