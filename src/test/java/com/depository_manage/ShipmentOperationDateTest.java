package com.depository_manage;

import com.depository_manage.controller.FileUploadController;
import com.depository_manage.controller.clck.ShipmentDetailsController;
import com.depository_manage.mapper.clck.DailyCounterMapper;
import com.depository_manage.mapper.clck.ShipmentDetailsMapper;
import com.depository_manage.service.clck.ShipmentImportService;
import com.depository_manage.service.clck.impl.DailyCounterServiceImpl;
import com.depository_manage.service.clck.impl.ShipmentDetailsServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Sheet;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public class ShipmentOperationDateTest {
    private SqlSession session;
    private MockMvc mvc;

    @Before
    public void setup() throws Exception {
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        for (String resource : new String[]{"mapper/clck/ShipmentDetailsMapper.xml", "mapper/clck/DailyCounterMapper.xml"}) {
            try (InputStream stream = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(stream, config, resource, config.getSqlFragments()).parse();
            }
        }
        session = new SqlSessionFactoryBuilder().build(config).openSession();
        try (Statement sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE daily_counter (date DATE PRIMARY KEY, counter INT NOT NULL)");
            sql.execute("CREATE TABLE shipment_details (id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "unique_identifier VARCHAR(100), invoice_number VARCHAR(100), customer VARCHAR(100), " +
                    "trade_mode VARCHAR(100), delivery_point VARCHAR(100), arrival_port_date DATE, " +
                    "arrival_date TIMESTAMP DEFAULT '2026-09-15 00:00:00', steel_grade VARCHAR(100), " +
                    "dimensions VARCHAR(100), weight DOUBLE DEFAULT 100, steel_mill VARCHAR(100), " +
                    "furnace_number VARCHAR(100), invoice_application VARCHAR(100), operation_type VARCHAR(100), " +
                    "supplier_batch_number VARCHAR(100), bundle_count INT, placement_area VARCHAR(100), " +
                    "purchaser VARCHAR(100), `time` TIMESTAMP DEFAULT '2026-09-16 12:34:56', " +
                    "unit_price DECIMAL(12,5), state VARCHAR(100) DEFAULT '正常')");
        }
        ShipmentDetailsController controller = new ShipmentDetailsController();
        ShipmentDetailsServiceImpl shipments = new ShipmentDetailsServiceImpl(session.getMapper(ShipmentDetailsMapper.class));
        DailyCounterServiceImpl counter = new DailyCounterServiceImpl(session.getMapper(DailyCounterMapper.class));
        ShipmentImportService imports = new ShipmentImportService(new JdbcTemplate(source), new ObjectMapper(), counter, shipments);
        ReflectionTestUtils.setField(controller, "shipmentDetailsService", shipments);
        ReflectionTestUtils.setField(controller, "shipmentImportService", imports);
        FileUploadController upload = new FileUploadController();
        ReflectionTestUtils.setField(upload, "shipmentImportService", imports);
        mvc = MockMvcBuilders.standaloneSetup(controller, upload).build();
    }

    @After
    public void close() {
        if (session != null) session.close();
    }

    private void insert(String uid, String operation) throws Exception {
        try (PreparedStatement sql = session.getConnection().prepareStatement(
                "INSERT INTO shipment_details (unique_identifier, operation_type) VALUES (?, ?)")) {
            sql.setString(1, uid);
            sql.setString(2, operation);
            sql.executeUpdate();
        }
    }

    private ResultActions submit(String path, String uid, String date) throws Exception {
        Map<String, String> request = new HashMap<>();
        request.put("uniqueIdentifier", uid);
        request.put("operationType", "入库");
        request.put("placementArea", "C10区");
        request.put("steelType", "江阴材");
        request.put("steelGrade", "3B");
        request.put("steelSize", "32.35");
        request.put("tradeMode", "一般贸易");
        request.put("weight", "100");
        request.put("area", "C10区");
        if (date != null) request.put("date", date);
        return mvc.perform(post("/shipment/" + path).contentType("application/json")
                .content(new ObjectMapper().writeValueAsBytes(request)));
    }

    private Timestamp latestTime(String uid, String operation, String column) throws Exception {
        try (PreparedStatement sql = session.getConnection().prepareStatement(
                "SELECT `" + column + "` FROM shipment_details WHERE unique_identifier = ? " +
                        "AND operation_type = ? ORDER BY id DESC LIMIT 1")) {
            sql.setString(1, uid);
            sql.setString(2, operation);
            try (ResultSet result = sql.executeQuery()) {
                assertTrue("Expected saved " + operation + " record for " + uid, result.next());
                return result.getTimestamp(1);
            }
        }
    }

    private int count() throws Exception {
        try (Statement sql = session.getConnection().createStatement();
             ResultSet result = sql.executeQuery("SELECT COUNT(*) FROM shipment_details")) {
            result.next();
            return result.getInt(1);
        }
    }

    @Test
    public void firstInboundUsesChosenDateForBothUnoperatedFormsAndPreservesArrivalDate() throws Exception {
        for (String operation : new String[]{null, ""}) {
            String uid = "first-" + operation;
            insert(uid, operation);
            submit("updateOperationType", uid, "2026-10-31").andExpect(status().isOk());
            assertEquals(Timestamp.valueOf("2026-10-31 00:00:00"), latestTime(uid, "入库", "time"));
            assertEquals(Timestamp.valueOf("2026-09-15 00:00:00"), latestTime(uid, "入库", "arrival_date"));
        }
        assertEquals(2, count());
    }

    @Test
    public void reentryCreatesInboundWithChosenDateAndPreservesOriginalMovement() throws Exception {
        insert("reentry", "入库");
        insert("reentry", "出库");
        submit("updateOperationType", "reentry", "2026-10-31").andExpect(status().isOk());
        assertEquals(3, count());
        assertEquals(Timestamp.valueOf("2026-10-31 00:00:00"), latestTime("reentry", "入库", "time"));
        assertEquals(Timestamp.valueOf("2026-09-16 12:34:56"), latestTime("reentry", "出库", "time"));
    }

    @Test
    public void outboundAndBothSupplierReturnRoutesSaveChosenDateOnlyOnNewMovement() throws Exception {
        String[] paths = {"stockOut", "tuiHuo", "returnShipment"};
        for (String path : paths) {
            insert(path, "入库");
            submit(path, path, "2026-10-31").andExpect(status().isOk());
            String operation = path.equals("stockOut") ? "出库" : "退货";
            assertEquals(Timestamp.valueOf("2026-10-31 00:00:00"), latestTime(path, operation, "time"));
            assertEquals(Timestamp.valueOf("2026-09-15 00:00:00"), latestTime(path, operation, "arrival_date"));
            assertEquals(Timestamp.valueOf("2026-09-16 12:34:56"), latestTime(path, "入库", "time"));
        }
    }

    @Test
    public void pcReturnUsesChosenDateForIdentifierAndBothSavedDates() throws Exception {
        String json = submit("returnPC", "unused", "2026-10-31").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String uid = new ObjectMapper().readTree(json).get(0).get("uniqueIdentifier").asText();
        assertEquals("261031-1", uid);
        assertEquals(Timestamp.valueOf("2026-10-31 00:00:00"), latestTime(uid, "返库", "time"));
        assertEquals(Timestamp.valueOf("2026-10-31 00:00:00"), latestTime(uid, "返库", "arrival_date"));
    }

    private ResultActions upload(String path, String arrivalDate, int rows) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (HSSFWorkbook workbook = new HSSFWorkbook()) {
            Sheet sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("header");
            for (int i = 1; i <= rows; i++) {
                sheet.createRow(i).createCell(path.equals("/upload") ? 3 : 9).setCellValue(742);
            }
            workbook.write(bytes);
        }
        return mvc.perform(multipart(path).file(new MockMultipartFile("file", "test.xls",
                        "application/vnd.ms-excel", bytes.toByteArray()))
                .param("arrivalPortDate", "2026-12-01").param("arrivalDate", arrivalDate)
                .param("invoiceNumber", "A").param("customer", "customer").param("tradeMode", "trade")
                .param("deliveryPoint", "point").param("purchaser", "buyer").param("steelGrade", "grade")
                .param("steelType", "mill").param("steelSize", "32.45*3.7"));
    }

    @Test
    public void excelImportsAndPcReturnsShareOneSequencePerArrivalDate() throws Exception {
        try (Statement sql = session.getConnection().createStatement()) {
            sql.execute("INSERT INTO daily_counter (date, counter) VALUES ('2026-12-15', 40)");
        }
        upload("/upload", "2026-12-15", 2).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].uniqueIdentifier").value("261215-41"))
                .andExpect(jsonPath("$[1].uniqueIdentifier").value("261215-42"));
        upload("/upload/freeUpod", "2026-12-11", 1).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].uniqueIdentifier").value("261211-1"));
        submit("returnPC", "unused", "2026-12-15").andExpect(status().isOk())
                .andExpect(jsonPath("$[0].uniqueIdentifier").value("261215-43"));
        upload("/upload/freeUpod", "2026-12-15", 1).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].uniqueIdentifier").value("261215-44"));
        assertEquals(5, count());
    }

    @Test
    public void callersWithoutDateOrWithBlankDateKeepCurrentTimeBehavior() throws Exception {
        for (String date : new String[]{null, "", " "}) {
            for (String path : new String[]{"updateOperationType", "stockOut", "tuiHuo", "returnPC"}) {
                String uid = path + "-" + date;
                if (!path.equals("returnPC")) insert(uid, path.equals("updateOperationType") ? null : "入库");
                long before = System.currentTimeMillis();
                String json = submit(path, uid, date).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString();
                String operation = "入库";
                if (path.equals("stockOut")) operation = "出库";
                if (path.equals("tuiHuo")) operation = "退货";
                if (path.equals("returnPC")) {
                    operation = "返库";
                    uid = new ObjectMapper().readTree(json).get(0).get("uniqueIdentifier").asText();
                }
                long saved = latestTime(uid, operation, "time").getTime();
                assertTrue("Missing date must use current time", saved >= before && saved <= System.currentTimeMillis());
            }
        }
    }

    @Test
    public void malformedAndImpossibleDatesReturnBadRequestWithoutChangingRecords() throws Exception {
        for (String date : new String[]{"2026-02-30", "2026-10-31junk", "not-a-date"}) {
            for (String path : new String[]{"updateOperationType", "stockOut", "tuiHuo", "returnShipment", "returnPC"}) {
                String uid = path + date;
                insert(uid, path.equals("updateOperationType") ? null : "入库");
                int before = count();
                submit(path, uid, date).andExpect(status().isBadRequest());
                assertEquals(before, count());
                try (PreparedStatement sql = session.getConnection().prepareStatement(
                        "SELECT operation_type, `time` FROM shipment_details WHERE unique_identifier = ?")) {
                    sql.setString(1, uid);
                    try (ResultSet result = sql.executeQuery()) {
                        assertTrue(result.next());
                        assertEquals(path.equals("updateOperationType") ? null : "入库", result.getString(1));
                        assertEquals(Timestamp.valueOf("2026-09-16 12:34:56"), result.getTimestamp(2));
                    }
                }
            }
        }
    }

    @Test
    public void selectedDateDoesNotBypassStockAndDuplicateInboundChecks() throws Exception {
        submit("stockOut", "empty", "2026-10-31").andExpect(status().isBadRequest());
        submit("tuiHuo", "empty", "2026-10-31").andExpect(status().isBadRequest());
        insert("duplicate", "入库");
        submit("updateOperationType", "duplicate", "2026-10-31").andExpect(status().isBadRequest());
        assertEquals(1, count());
        assertEquals(Timestamp.valueOf("2026-09-16 12:34:56"), latestTime("duplicate", "入库", "time"));
    }
}
