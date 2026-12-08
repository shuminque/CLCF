package com.depository_manage;

import com.depository_manage.audit.ShipmentAuditAspect;
import com.depository_manage.audit.ShipmentAuditRepository;
import com.depository_manage.controller.FileUploadController;
import com.depository_manage.entity.ShipmentDetails;
import com.depository_manage.entity.User;
import com.depository_manage.mapper.clck.ShipmentDetailsMapper;
import com.depository_manage.pojo.UserP;
import com.depository_manage.security.bean.LoginType;
import com.depository_manage.security.bean.UserToken;
import com.depository_manage.service.clck.ShipmentDetailsService;
import com.depository_manage.service.clck.impl.ShipmentDetailsServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockMultipartHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.*;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ShipmentAuditTest {
    private JdbcTemplate jdbc;
    private ShipmentAuditRepository repository;
    private ShipmentDetailsMapper mapper;
    private DataSourceTransactionManager transactions;
    private ShipmentDetailsService service;
    private final ObjectMapper json = new ObjectMapper();

    @Before
    public void setup() throws Exception {
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:"
                + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE shipment_details (id INT AUTO_INCREMENT PRIMARY KEY, "
                + "unique_identifier VARCHAR(255), invoice_number VARCHAR(255), customer VARCHAR(255), "
                + "trade_mode VARCHAR(100), delivery_point VARCHAR(255), arrival_port_date DATE, arrival_date DATE, "
                + "steel_grade VARCHAR(255), dimensions VARCHAR(100), weight DECIMAL(10,3), steel_mill VARCHAR(255), "
                + "furnace_number VARCHAR(255), invoice_application VARCHAR(255), operation_type VARCHAR(100), "
                + "supplier_batch_number VARCHAR(255), bundle_count INT, placement_area VARCHAR(255), "
                + "purchaser VARCHAR(255), time DATE, unit_price DECIMAL(10,5) DEFAULT 0, state VARCHAR(255))");
        Configuration config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), source));
        String resource = "mapper/clck/ShipmentDetailsMapper.xml";
        try (InputStream stream = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, config, resource, config.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(config);
        mapper = new SqlSessionTemplate(factory).getMapper(ShipmentDetailsMapper.class);
        transactions = new DataSourceTransactionManager(source);
        repository = spy(new ShipmentAuditRepository(jdbc));
        repository.initialize();
        repository.initialize(); // Idempotent schema initialization.
        service = proxy(new ShipmentDetailsServiceImpl(mapper));
        request(new MockHttpServletRequest("PUT", "/shipment/update/1"));
    }

    private ShipmentDetailsService proxy(ShipmentDetailsServiceImpl target) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new ShipmentAuditAspect(repository, json, transactions));
        return factory.getProxy();
    }

    private void request(MockHttpServletRequest request) {
        User user = new User();
        user.setId(12);
        user.setUname("操作员");
        user.setEntryDate(new Date());
        UserToken token = new UserToken(LoginType.EMAIl_PASSWORD, "operator@example.com", "secret-password");
        token.setUser(new UserP(user));
        request.setAttribute("userToken", token);
        request.setRemoteAddr("192.168.1.20");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private int seed(String uid, String operation, int weight) {
        jdbc.update("INSERT INTO shipment_details (unique_identifier, operation_type, weight, "
                        + "arrival_date, steel_mill, steel_grade, dimensions, trade_mode, customer, placement_area) "
                        + "VALUES (?, ?, ?, '2026-11-02', 'mill', 'grade', 'FB', 'trade', 'customer', 'C10')",
                uid, operation, weight);
        return jdbc.queryForObject("SELECT MAX(id) FROM shipment_details", Integer.class);
    }

    private List<Map<String, Object>> logs() { return jdbc.queryForList("SELECT * FROM operation_log ORDER BY id"); }

    @After
    public void cleanup() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        if (jdbc != null) {
            try (java.sql.Connection connection = jdbc.getDataSource().getConnection();
                 java.sql.Statement statement = connection.createStatement()) {
                statement.execute("SHUTDOWN");
            }
        }
    }

    @Test
    public void editKeepsTrustedActorAndCompleteBeforeAfterEvenWhenMaterialIdChanges() throws Exception {
        int id = seed("old-material", null, 7276);
        ShipmentDetails edit = new ShipmentDetails();
        edit.setId(id); edit.setUniqueIdentifier("new-material"); edit.setWeight(7000.0);
        service.updateShipmentDetail(edit);
        Map<String, Object> entry = logs().get(0);
        assertEquals("UPDATE", entry.get("change_type"));
        assertEquals(12, ((Number) entry.get("user_id")).intValue());
        assertEquals("operator@example.com", entry.get("account"));
        assertEquals("操作员", entry.get("user_name"));
        assertEquals("192.168.1.20", entry.get("client_ip"));
        assertEquals("new-material", entry.get("unique_identifier"));
        JsonNode before = json.readTree(entry.get("before_data").toString());
        JsonNode after = json.readTree(entry.get("after_data").toString());
        assertEquals("old-material", before.get("unique_identifier").asText());
        assertEquals(7276, before.get("weight").asInt());
        assertEquals(7000, after.get("weight").asInt());
        assertTrue(before.get("operation_type").isNull());
        assertFalse(entry.toString().contains("secret-password"));
    }

    @Test
    public void batchDeletePreservesEachDeletedRowAndOneRequestId() {
        int first = seed("first", null, 7276), second = seed("second", "入库", 7074);
        int other = seed("other", "入库", 7167);
        assertTrue(service.batchDeleteShipmentDetails(Arrays.asList(first, second)));
        List<Map<String, Object>> rows = logs();
        assertEquals(2, rows.size());
        assertEquals(rows.get(0).get("request_id"), rows.get(1).get("request_id"));
        assertTrue(rows.get(0).get("target_data").toString().contains("ids"));
        assertEquals("DELETE", rows.get(0).get("change_type"));
        assertNotNull(rows.get(0).get("before_data"));
        assertNull(rows.get(0).get("after_data"));
        assertNotNull(service.getShipmentDetailById(other));
        assertNull(service.getShipmentDetailById(first));
        assertEquals(2, logs().size()); // Reads never add audit entries.
    }

    @Test
    public void batchImportUsesGeneratedDatabaseIdsIncludingNullMaterialIdAndLogsOnlyFilename() {
        MockMultipartHttpServletRequest request = new MockMultipartHttpServletRequest();
        request.setMethod("POST"); request.setRequestURI("/upload");
        request.addFile(new MockMultipartFile("file", "C:\\private\\arrival.xlsx", "application/octet-stream", "file-secret".getBytes()));
        request(request);
        List<ShipmentDetails> imported = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ShipmentDetails item = new ShipmentDetails();
            item.setUniqueIdentifier(i == 2 ? null : "material-" + i);
            item.setWeight(i == 2 ? null : 7000.0 + i);
            imported.add(item);
        }
        service.saveAll(imported);
        assertEquals(3, logs().size());
        for (int i = 0; i < imported.size(); i++) {
            Map<String, Object> entry = logs().get(i);
            assertNotNull(imported.get(i).getId());
            assertEquals(imported.get(i).getId().intValue(), ((Number) entry.get("record_id")).intValue());
            assertEquals("INSERT", entry.get("change_type"));
            assertEquals("导入", entry.get("operation"));
            assertEquals("arrival.xlsx", entry.get("source_file"));
            assertNull(entry.get("before_data"));
            assertFalse(entry.toString().contains("file-secret"));
        }
    }

    @Test
    public void stockOutLogsOnlyTheNewFlowUnderItsActualId() throws Exception {
        int initial = seed("material", "入库", 7276);
        service.stockOut("material", new Date());
        Map<String, Object> entry = logs().get(0);
        assertEquals("出库", entry.get("operation"));
        assertEquals("INSERT", entry.get("change_type"));
        assertTrue(((Number) entry.get("record_id")).intValue() > initial);
        assertEquals("出库", json.readTree(entry.get("after_data").toString()).get("operation_type").asText());
        assertEquals(1, logs().size());
    }

    @Test
    public void unavailableAuditInsertRollsBackTheMaterialEditAndRecordsAFailedAttempt() {
        int id = seed("material", null, 7276);
        doAnswer(invocation -> {
            List<Object[]> rows = invocation.getArgument(0);
            if (!"FAILED".equals(rows.get(0)[6])) throw new IllegalStateException("audit insert failed");
            return invocation.callRealMethod();
        }).when(repository).append(anyList());
        ShipmentDetails edit = new ShipmentDetails(); edit.setId(id); edit.setWeight(1.0);
        try { service.updateShipmentDetail(edit); fail("Expected audit failure"); }
        catch (IllegalStateException expected) { assertEquals("audit insert failed", expected.getMessage()); }
        assertEquals(7276, jdbc.queryForObject("SELECT weight FROM shipment_details WHERE id=?", Integer.class, id).intValue());
        assertEquals(1, logs().size());
        assertEquals("FAILED", logs().get(0).get("change_type"));
    }

    @Test
    public void checkedFailureAfterAWriteRollsBackBusinessAndSuccessLog() throws Exception {
        seed("material", "入库", 7276);
        ShipmentDetailsService failing = proxy(new ShipmentDetailsServiceImpl(mapper) {
            @Override public void stockOut(String uid, Date time) throws Exception {
                super.stockOut(uid, time);
                throw new Exception("模拟业务失败");
            }
        });
        try { failing.stockOut("material", new Date()); fail("Expected checked failure"); }
        catch (Exception expected) { assertEquals("模拟业务失败", expected.getMessage()); }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM shipment_details", Integer.class).intValue());
        assertEquals(1, logs().size());
        assertEquals("FAILED", logs().get(0).get("change_type"));
        assertTrue(logs().get(0).get("error_message").toString().contains("模拟业务失败"));
    }

    @Test
    public void missingDeleteIsExplicitlyNoChangeAndNonHttpActorIsSystem() {
        RequestContextHolder.resetRequestAttributes();
        assertFalse(service.deleteShipmentDetailById(999));
        assertEquals("NO_CHANGE", logs().get(0).get("change_type"));
        assertEquals("SYSTEM", logs().get(0).get("account"));
        assertEquals(999, ((Number) logs().get(0).get("record_id")).intValue());
    }

    @Test
    public void invalidExcelIsAuditedEvenBeforeTheMaterialServiceIsCalled() {
        request(new MockHttpServletRequest("POST", "/upload"));
        AspectJProxyFactory factory = new AspectJProxyFactory(new FileUploadController());
        factory.addAspect(new ShipmentAuditAspect(repository, json, transactions));
        FileUploadController controller = factory.getProxy();
        assertEquals(400, controller.handleFileUpload(new MockMultipartFile("file", "unsupported.csv", "text/plain", new byte[0]),
                "", "customer", "trade", "ZAB", "buyer", new Date(), new Date(), "grade", "mill", "FB", null).getStatusCodeValue());
        assertEquals(1, logs().size());
        assertEquals("FAILED", logs().get(0).get("change_type"));
        assertEquals("unsupported.csv", logs().get(0).get("source_file"));
    }

    @Test
    public void invoiceAuditKeepsUpdatedRowsWhenPriceAndInvoiceNoLongerMatchOldFilter() throws Exception {
        int first = seed("first", "入库", 7276), second = seed("second", "出库", 7276);
        int excluded = seed("excluded", "入库", 7074);
        jdbc.update("UPDATE shipment_details SET unit_price=5, invoice_application='未结算'");
        jdbc.update("UPDATE shipment_details SET customer='other' WHERE id=?", excluded);
        service.updateInvoiceApplication("2026-11-02", "mill", "grade", "FB", "trade", "customer", "已结算",
                new BigDecimal("5"), new BigDecimal("6"), true, "未结算");
        List<Map<String, Object>> entries = logs();
        assertEquals(2, entries.size());
        assertEquals(first, ((Number) entries.get(0).get("record_id")).intValue());
        assertEquals(second, ((Number) entries.get(1).get("record_id")).intValue());
        for (Map<String, Object> entry : entries) {
            assertEquals(5, json.readTree(entry.get("before_data").toString()).get("unit_price").asInt());
            assertEquals(6, json.readTree(entry.get("after_data").toString()).get("unit_price").asInt());
        }
    }
}
