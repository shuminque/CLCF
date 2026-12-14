package com.depository_manage.service.clck;

import com.depository_manage.entity.ShipmentDetails;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.annotation.PostConstruct;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class ShipmentImportService {
    private static final DateTimeFormatter ID_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final TypeReference<List<ShipmentDetails>> SHIPMENTS = new TypeReference<List<ShipmentDetails>>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final DailyCounterService counter;
    private final ShipmentDetailsService shipments;

    public ShipmentImportService(@Qualifier("clckJdbcTemplate") JdbcTemplate jdbc, ObjectMapper json,
                                 DailyCounterService counter, ShipmentDetailsService shipments) {
        this.jdbc = jdbc;
        this.json = json;
        this.counter = counter;
        this.shipments = shipments;
    }

    @PostConstruct
    public void initialize() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS shipment_import_request ("
                + "request_key CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, "
                + "payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, "
                + "response_json LONGTEXT NULL, PRIMARY KEY (request_key)"
                + ") ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4");
    }

    @Transactional(transactionManager = "clckTransactionManager", rollbackFor = Exception.class)
    public List<ShipmentDetails> importShipments(String requestKey, List<ShipmentDetails> rows) throws IOException {
        if (requestKey != null) {
            if (!requestKey.matches("[0-9a-f]{32}")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid import request key");
            }
            String payloadHash = DigestUtils.sha256Hex(json.writeValueAsBytes(rows));
            jdbc.update("INSERT INTO shipment_import_request (request_key, payload_hash) VALUES (?, ?) "
                    + "ON DUPLICATE KEY UPDATE request_key = request_key", requestKey, payloadHash);
            String storedResponse = jdbc.queryForObject(
                    "SELECT payload_hash, response_json FROM shipment_import_request WHERE request_key = ? FOR UPDATE",
                    (result, row) -> {
                        if (!payloadHash.equals(result.getString("payload_hash"))) {
                            throw new ResponseStatusException(HttpStatus.CONFLICT, "Import request key was already used");
                        }
                        return result.getString("response_json");
                    }, requestKey);
            if (storedResponse != null) {
                return json.readValue(storedResponse, SHIPMENTS);
            }
        }

        rows = saveWithArrivalIdentifiers(rows);
        if (requestKey != null) {
            jdbc.update("UPDATE shipment_import_request SET response_json = ? WHERE request_key = ?",
                    json.writeValueAsString(rows), requestKey);
        }
        return rows;
    }

    @Transactional(transactionManager = "clckTransactionManager", rollbackFor = Exception.class)
    public List<ShipmentDetails> saveWithArrivalIdentifiers(List<ShipmentDetails> rows) {
        if (rows.isEmpty()) return rows;

        // 按到货日期顺序锁定计数器，同一天的材料按原始行序编号。
        Map<LocalDate, List<ShipmentDetails>> byDate = new TreeMap<>();
        for (ShipmentDetails row : rows) {
            if (row.getArrivalDate() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少到货日期");
            }
            LocalDate arrivalDate = row.getArrivalDate().toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
            byDate.computeIfAbsent(arrivalDate, date -> new ArrayList<>()).add(row);
        }
        byDate.forEach((arrivalDate, batch) -> {
            int number = counter.reserveCounters(arrivalDate, batch.size());
            String prefix = arrivalDate.format(ID_DATE) + "-";
            for (ShipmentDetails row : batch) {
                row.setUniqueIdentifier(prefix + number++);
            }
        });
        return shipments.saveAll(rows);
    }
}
