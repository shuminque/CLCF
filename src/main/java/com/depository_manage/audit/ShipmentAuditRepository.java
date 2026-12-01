package com.depository_manage.audit;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Repository;

import javax.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Repository
public class ShipmentAuditRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public ShipmentAuditRepository(@Qualifier("clckJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    @PostConstruct
    public void initialize() {
        ResourceDatabasePopulator script = new ResourceDatabasePopulator(new ClassPathResource("db/operation-log.sql"));
        script.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        script.execute(Objects.requireNonNull(jdbc.getDataSource()));
    }

    public Map<Integer, Map<String, Object>> snapshot(String where, Map<String, ?> parameters, boolean lock) {
        List<Map<String, Object>> rows = named.queryForList("SELECT * FROM shipment_details WHERE " + where
                + " ORDER BY id" + (lock ? " FOR UPDATE" : ""), parameters);
        Map<Integer, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            // Keep JSON field names stable on databases returning uppercase JDBC labels.
            Map<String, Object> normalized = new LinkedHashMap<>();
            row.forEach((key, value) -> normalized.put(key.toLowerCase(Locale.ROOT), value));
            result.put(((Number) normalized.get("id")).intValue(), normalized);
        }
        return result;
    }

    public void append(List<Object[]> rows) {
        if (rows.isEmpty()) return;
        jdbc.batchUpdate("INSERT INTO operation_log (request_id, operated_at, user_id, account, user_name, "
                + "operation, change_type, record_id, unique_identifier, request_method, request_path, client_ip, "
                + "source_file, service_method, target_data, before_data, after_data, error_message) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
    }
}
