package com.mealhub.canal.client;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.client.CanalConnectors;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.mealhub.canal.CanalBinlogEventAdapter;
import com.mealhub.config.props.CanalProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.canal", name = "enabled", havingValue = "true")
public class CanalClientRunner {
    private final CanalProperties canalProperties;
    private final CanalBinlogEventAdapter binlogEventAdapter;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @PostConstruct
    public void start() {
        if (running.compareAndSet(false, true)) {
            executor.submit(this::consumeLoop);
            log.info("Canal client started");
        }
    }

    @PreDestroy
    public void stop() {
        running.set(false);
        executor.shutdownNow();
    }

    private void consumeLoop() {
        while (running.get()) {
            CanalConnector connector = null;
            try {
                connector = CanalConnectors.newSingleConnector(
                        new InetSocketAddress(canalProperties.host(), canalProperties.port()),
                        canalProperties.destination(),
                        canalProperties.username(),
                        canalProperties.password()
                );

                connector.connect();
                if (canalProperties.filter() != null && !canalProperties.filter().isBlank()) {
                    connector.subscribe(canalProperties.filter());
                } else {
                    connector.subscribe(".*\\..*");
                }
                connector.rollback();

                while (running.get()) {
                    Message message = connector.getWithoutAck(canalProperties.batchSize());
                    long batchId = message.getId();
                    List<CanalEntry.Entry> entries = message.getEntries();
                    if (batchId == -1 || entries == null || entries.isEmpty()) {
                        sleep(canalProperties.pollIntervalMs());
                        continue;
                    }

                    try {
                        handleEntries(entries);
                        connector.ack(batchId);
                    } catch (Exception e) {
                        log.error("Canal handle batch failed, rollback batchId={}", batchId, e);
                        connector.rollback(batchId);
                    }
                }
            } catch (Exception e) {
                log.error("Canal consume loop error, will reconnect", e);
                sleep(3000);
            } finally {
                if (connector != null) {
                    try {
                        connector.disconnect();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private void handleEntries(List<CanalEntry.Entry> entries) throws Exception {
        for (CanalEntry.Entry entry : entries) {
            if (entry.getEntryType() != CanalEntry.EntryType.ROWDATA) {
                continue;
            }
            CanalEntry.RowChange rowChange = CanalEntry.RowChange.parseFrom(entry.getStoreValue());
            CanalEntry.EventType eventType = rowChange.getEventType();
            if (eventType == CanalEntry.EventType.QUERY) {
                continue;
            }

            String table = entry.getHeader().getTableName();
            if (!"voucher".equalsIgnoreCase(table)) {
                continue;
            }

            for (CanalEntry.RowData rowData : rowChange.getRowDatasList()) {
                List<CanalEntry.Column> columns = eventType == CanalEntry.EventType.DELETE
                        ? rowData.getBeforeColumnsList()
                        : rowData.getAfterColumnsList();
                extractVoucherId(columns).ifPresent(binlogEventAdapter::onVoucherRowChanged);
            }
        }
    }

    private Optional<Long> extractVoucherId(List<CanalEntry.Column> columns) {
        for (CanalEntry.Column column : columns) {
            if ("id".equalsIgnoreCase(column.getName())) {
                try {
                    return Optional.of(Long.parseLong(column.getValue()));
                } catch (Exception ignored) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    private void sleep(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
