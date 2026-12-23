package com.example.file_converter;

import com.example.file_converter.entity.Status;
import com.example.file_converter.repository.InboxRepository;
import com.example.file_converter.repository.OutboxRepository;
import com.example.file_converter.schedule.OutboxScheduler;
import com.example.file_converter.service.ConversionProcessor;
import com.example.file_converter.service.MinioStorageService;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1, topics = {"file.uploaded", "pdf.stored"})
@Testcontainers
public abstract class BaseIntegrationTest {

    private static final String BROKERS_PROPERTY = "spring.embedded.kafka.brokers";

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16")
            .withDatabaseName("fileconverter_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @MockitoBean
    protected MinioStorageService storage;

    @Autowired
    protected KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    protected ConversionProcessor processor;
    @Autowired
    protected OutboxScheduler scheduler;
    @Autowired
    protected InboxRepository inboxRepository;
    @Autowired
    protected OutboxRepository outboxRepository;

    @BeforeEach
    void cleanDatabase() {
        outboxRepository.deleteAll();
        inboxRepository.deleteAll();
    }

    protected void awaitInboxStatus(String eventId, Status expected, Duration timeout) throws InterruptedException {
        UUID id = UUID.fromString(eventId);
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            var maybe = inboxRepository.findById(id);
            if (maybe.isPresent() && maybe.get().getStatus() == expected) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Inbox " + eventId + " не достиг статуса " + expected + " за " + timeout);
    }

    protected String pollMessageContaining(String topic, String substring, Duration timeout) {
        String brokers = System.getProperty(BROKERS_PROPERTY);

        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-consumer-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + timeout.toMillis();
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (var record : records) {
                    if (record.value() != null && record.value().contains(substring)) {
                        return record.value();
                    }
                }
            }
        }
        throw new AssertionError("Сообщение с '" + substring + "' не пришло в топик " + topic + " за " + timeout);
    }
}